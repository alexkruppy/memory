package com.enterprise.memory.retrieval;

import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.domain.support.TextSupport;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Гибридный поиск по памяти: объединяет семантический (векторный) поиск,
 * текстовый (по токенам) поиск по контенту и фактам, и расширение по графу знаний.
 * Ранжирование — Reciprocal Rank Fusion (RRF): устойчиво работает при разных шкалах
 * оценок компонентов и не требует нормализации.
 */
public class HybridRetrievalService {

    /** Константа RRF: смягчает вклад ранга и не даёт оценке уйти в ноль. */
    static final double RRF_K = 60.0;

    private final EmbeddingPort embeddings;
    private final VectorIndexPort vectors;
    private final ContentRepository contents;
    private final KnowledgeRepository knowledge;
    private final GraphPort graph;

    public HybridRetrievalService(EmbeddingPort embeddings, VectorIndexPort vectors,
                                  ContentRepository contents, KnowledgeRepository knowledge, GraphPort graph) {
        this.embeddings = embeddings;
        this.vectors = vectors;
        this.contents = contents;
        this.knowledge = knowledge;
        this.graph = graph;
    }

    public RetrievalResult search(String tenantId, RetrievalQuery query) {
        Map<String, RetrievedItem> merged = new LinkedHashMap<>();

        // 1. Семантический канал
        List<RetrievedItem> vectorHits = vectorSearch(tenantId, query);

        // 2. Текстовый канал (контент + факты)
        List<RetrievedItem> keywordHits = keywordSearch(tenantId, query);

        // Детерминированные hash-эмбеддинги дают много случайного шума. Если
        // текстовый канал уже нашёл совпадения, не разбавляем ими контекст ответа.
        if (!keywordHits.isEmpty() && isDeterministicEmbeddings()) {
            vectorHits = List.of();
        }
        merge(merged, vectorHits, "vector");
        merge(merged, keywordHits, "text");

        // 3. Граф знаний: расширение от заданной сущности
        List<RetrievedItem> graphItems = graphSearch(tenantId, query);
        merge(merged, graphItems, "graph");

        List<RetrievedItem> items = merged.values().stream()
                .sorted(Comparator.comparingDouble(RetrievedItem::score).reversed())
                .limit(query.topK())
                .toList();

        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("vector", vectorHits.size());
        diagnostics.put("text", keywordHits.size());
        diagnostics.put("graph", graphItems.size());
        diagnostics.put("rrfK", RRF_K);
        diagnostics.put("topK", query.topK());
        diagnostics.put("embeddingModel", embeddings.modelId());
        return new RetrievalResult(query.text(), items, Instant.now(), diagnostics);
    }

    /** Последовательное слияние списков ранжированных элементов методом RRF. */
    static void merge(Map<String, RetrievedItem> target, List<RetrievedItem> ranked, String component) {
        int rank = 0;
        for (RetrievedItem item : ranked) {
            rank++;
            String key = item.itemType() + "|" + item.id();
            double rrf = 1.0 / (RRF_K + rank);
            RetrievedItem existing = target.get(key);
            if (existing == null) {
                Map<String, Double> components = new LinkedHashMap<>(item.componentScores());
                components.put(component, rrf);
                target.put(key, new RetrievedItem(item.itemType(), item.id(), item.title(), item.text(), rrf,
                        item.sourceId(), item.contentId(), item.locator(), item.quote(), components));
            } else {
                Map<String, Double> components = new LinkedHashMap<>(existing.componentScores());
                components.put(component, components.getOrDefault(component, 0.0) + rrf);
                double newScore = existing.score() + rrf;
                target.put(key, new RetrievedItem(existing.itemType(), existing.id(), existing.title(),
                        existing.text(), newScore, existing.sourceId(), existing.contentId(),
                        existing.locator(), existing.quote(), components));
            }
        }
    }

    private List<RetrievedItem> vectorSearch(String tenantId, RetrievalQuery query) {
        if (query.text().isBlank()) {
            return List.of();
        }
        float[] vector = embeddings.embed(query.text());
        List<VectorIndexPort.VectorHit> hits = vectors.search(tenantId, vector, query.topK() * 3, query.itemTypes());
        List<RetrievedItem> items = new ArrayList<>();
        for (VectorIndexPort.VectorHit hit : hits) {
            Map<String, String> meta = hit.metadata();
            items.add(new RetrievedItem(hit.type(), hit.itemId(),
                    meta.getOrDefault("title", truncate(hit.text(), 120)),
                    hit.text(), hit.score(),
                    meta.getOrDefault("sourceId", ""),
                    meta.getOrDefault("contentId", ""),
                    meta.get("locator"),
                    meta.get("quote"),
                    Map.of("vector", hit.score())));
        }
        return items;
    }

    private List<RetrievedItem> keywordSearch(String tenantId, RetrievalQuery query) {
        if (query.text().isBlank()) {
            return List.of();
        }
        List<RetrievedItem> items = new ArrayList<>();
        if (query.itemTypes().contains(RetrievalItemType.CONTENT)) {
            int rank = 0;
            for (NormalizedContent content : contents.searchText(tenantId, query.text(), query.topK())) {
                rank++;
                int matches = matchCount(content.title() + " " + content.text(), query.text());
                Segment bestSegment = null;
                int bestSegmentMatches = 0;
                if (content.segments() != null) {
                    for (Segment segment : content.segments()) {
                        if (segment == null || segment.text() == null || segment.text().isBlank()) {
                            continue;
                        }
                        int segmentMatches = matchCount(segment.text(), query.text());
                        if (segmentMatches > bestSegmentMatches) {
                            bestSegmentMatches = segmentMatches;
                            bestSegment = segment;
                        }
                    }
                }
                String text = bestSegment == null ? content.text() : bestSegment.text();
                String locator = bestSegment == null ? null : bestSegment.locator();
                String quote = bestSegment == null ? null : bestSentence(bestSegment.text(), query.text());
                double score = rrfScore(rank) + textScore(matches);
                items.add(new RetrievedItem(RetrievalItemType.CONTENT, "content:" + content.contentId(),
                        content.title(), truncate(text, 500), score,
                        content.sourceId(), content.contentId(), locator, quote,
                        Map.of("text", score)));
            }
        }
        if (query.itemTypes().contains(RetrievalItemType.FACT)) {
            int rank = 0;
            for (MemoryFact fact : knowledge.searchFacts(tenantId, query.text(), query.topK())) {
                rank++;
                RetrievedItem item = toItem(fact, rrfScore(rank), Map.of("text", rrfScore(rank)));
                items.add(item);
            }
        }
        return items.stream()
                .sorted(Comparator.comparingDouble(RetrievedItem::score).reversed())
                .toList();
    }

    private List<RetrievedItem> graphSearch(String tenantId, RetrievalQuery query) {
        if (!query.includeGraph() || query.entityId() == null || query.entityId().isBlank()) {
            return List.of();
        }
        List<RetrievedItem> items = new ArrayList<>();
        for (String neighborId : graph.neighbors(tenantId, query.entityId(), query.graphDepth())) {
            knowledge.findEntity(tenantId, neighborId).ifPresent(entity ->
                    items.add(new RetrievedItem(RetrievalItemType.ENTITY, "entity:" + entity.id(),
                            entity.name(), entity.name() + " (" + entity.kind() + ")", 1.0,
                            entity.sourceId(), null, null, null, Map.of("graph", 1.0))));
        }
        return items;
    }

    private static RetrievedItem toItem(MemoryFact fact, double score, Map<String, Double> components) {
        String text = fact.subjectName() + " " + fact.predicate()
                + (fact.objectText() == null || fact.objectText().isBlank() ? "" : ": " + fact.objectText());
        String sourceId = fact.sourceId();
        String contentId = null;
        String locator = null;
        String quote = null;
        if (!fact.evidence().isEmpty()) {
            var evidence = fact.evidence().get(0);
            sourceId = evidence.sourceId() == null ? sourceId : evidence.sourceId();
            contentId = evidence.contentId();
            locator = evidence.locator();
            quote = evidence.quote();
        }
        return new RetrievedItem(RetrievalItemType.FACT, "fact:" + fact.id(),
                fact.subjectName() + " — " + fact.predicate(), text, score,
                sourceId, contentId, locator, quote, components);
    }

    private static double rrfScore(int rank) {
        return 1.0 / (RRF_K + rank);
    }

    private static double textScore(int matchCount) {
        return Math.min(0.5, matchCount * 0.1);
    }

    private boolean isDeterministicEmbeddings() {
        String model = embeddings.modelId();
        return model != null && model.toLowerCase(Locale.ROOT).contains("deterministic");
    }

    private static int matchCount(String haystack, String query) {
        int count = 0;
        for (String term : TextSupport.searchTerms(query)) {
            if (TextSupport.containsSearchTerm(haystack, term)) {
                count++;
            }
        }
        return count;
    }

    private static String bestSentence(String text, String query) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String[] sentences = text.split("(?<=[.!?])\\s+|\\n+");
        String best = null;
        int bestMatches = 0;
        for (String sentence : sentences) {
            String candidate = sentence.strip();
            if (candidate.isBlank()) {
                continue;
            }
            int matches = matchCount(candidate, query);
            if (matches > bestMatches) {
                bestMatches = matches;
                best = candidate;
            }
        }
        if (best == null || bestMatches == 0) {
            return truncate(text.strip(), 300);
        }
        return truncate(best, 300);
    }

    private static String truncate(String text, int max) {
        if (text == null || text.length() <= max) {
            return text == null ? "" : text;
        }
        return text.substring(0, max) + "…";
    }
}