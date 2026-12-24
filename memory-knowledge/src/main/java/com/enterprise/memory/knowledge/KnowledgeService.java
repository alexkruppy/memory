package com.enterprise.memory.knowledge;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.domain.support.TextSupport;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Knowledge layer: extraction, persistence, graph updates, and vector indexing.
 * Supports source-aware chunked content (text/document/audio/video segments).
 */
public class KnowledgeService {

    private final AiInterpreter interpreter;
    private final KnowledgeRepository knowledge;
    private final GraphPort graph;
    private final VectorIndexPort vectors;
    private final EmbeddingPort embeddings;

    public KnowledgeService(AiInterpreter interpreter, KnowledgeRepository knowledge, GraphPort graph,
                            VectorIndexPort vectors, EmbeddingPort embeddings) {
        this.interpreter = interpreter;
        this.knowledge = knowledge;
        this.graph = graph;
        this.vectors = vectors;
        this.embeddings = embeddings;
    }

    /**
     * INTERPRET: extract entities/facts/relations from content.
     * For heterogeneous sources content is chunked into segments; extraction runs per segment
     * and results are merged so LLM sees focused context and evidence stays traceable.
     */
    public KnowledgeValidator.ValidatedExtraction extract(NormalizedContent content) {
        List<Segment> segments = effectiveSegments(content);
        if (segments.size() <= 1) {
            Segment only = segments.isEmpty() ? null : segments.get(0);
            String text = only == null ? content.text() : only.text();
            return interpreter.extract(content.sourceId(), content.sourceType(), content.title(), text, content.language());
        }

        List<KnowledgeValidator.ValidatedExtraction> parts = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        RuntimeException firstFailure = null;
        for (Segment segment : segments) {
            String text = segment.text();
            if (text == null || text.isBlank()) {
                continue;
            }
            String title = (content.title() == null ? "" : content.title()) + " [" + segment.locator() + "]";
            try {
                KnowledgeValidator.ValidatedExtraction part = interpreter.extract(
                        content.sourceId(), content.sourceType(), title, text, content.language());
                if (part == null) {
                    failures.add(segment.locator() + ": пустой ответ интерпретатора");
                    continue;
                }
                parts.add(part);
            } catch (RuntimeException e) {
                if (firstFailure == null) {
                    firstFailure = e;
                }
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                failures.add(segment.locator() + ": " + message);
            }
        }
        if (parts.isEmpty()) {
            if (firstFailure != null) {
                throw firstFailure;
            }
            return interpreter.extract(content.sourceId(), content.sourceType(), content.title(), content.text(), content.language());
        }
        KnowledgeValidator.ValidatedExtraction merged = mergeExtractions(parts);
        if (merged == null) {
            throw new IllegalStateException("Не удалось объединить результаты извлечения знаний");
        }
        if (failures.isEmpty()) {
            return merged;
        }
        List<String> warnings = new ArrayList<>(merged.warnings());
        for (String failure : failures) {
            warnings.add("Сегмент пропущен при извлечении знаний: " + failure);
        }
        return new KnowledgeValidator.ValidatedExtraction(merged.payload(), List.copyOf(warnings), merged.violations());
    }

    /** PERSIST: save entities/facts/relations and update graph. */
    public PersistedResult persist(String tenantId, NormalizedContent content,
                                   KnowledgeValidator.ValidatedExtraction validated) {
        PreparedKnowledge prepared = prepare(tenantId, content, validated);
        knowledge.saveEntities(tenantId, prepared.entities());
        knowledge.saveFacts(tenantId, prepared.facts());
        knowledge.saveRelations(tenantId, prepared.relations());
        for (MemoryEntity entity : prepared.entities()) {
            graph.upsertEntity(tenantId, entity);
        }
        for (EntityRelation relation : prepared.relations()) {
            graph.upsertRelation(tenantId, relation);
        }
        return new PersistedResult(prepared.entities().size(), prepared.facts().size(),
                prepared.relations().size());
    }

    /**
     * INDEX: index content segments, entities and facts into vector store.
     * Segments are indexed individually for precise retrieval on heterogeneous sources.
     */
    public IndexResult index(String tenantId, NormalizedContent content,
                             KnowledgeValidator.ValidatedExtraction validated) {
        PreparedKnowledge prepared = prepare(tenantId, content, validated);
        int count = 0;

        List<Segment> segments = effectiveSegments(content);
        for (Segment segment : segments) {
            String segText = segment.text();
            if (segText == null || segText.isBlank()) {
                continue;
            }
            String title = content.title() == null ? "" : content.title();
            String vectorText = (title.isBlank() ? "" : title + ". ") + segText;
            Map<String, String> meta = new LinkedHashMap<>();
            meta.put("contentId", content.contentId());
            meta.put("sourceId", content.sourceId());
            meta.put("title", title);
            meta.put("locator", segment.locator());
            meta.put("segmentIndex", String.valueOf(segment.index()));
            vectors.upsert(tenantId, "content:" + content.contentId() + ":seg:" + segment.index(),
                    RetrievalItemType.CONTENT, vectorText, embeddings.embed(segText), meta);
            count++;
        }

        for (MemoryEntity entity : prepared.entities()) {
            String text = entity.name()
                    + (entity.aliases().isEmpty() ? "" : " " + String.join(", ", entity.aliases()))
                    + " (" + entity.kind() + ")";
            vectors.upsert(tenantId, "entity:" + entity.id(), RetrievalItemType.ENTITY, text,
                    embeddings.embed(text),
                    Map.of("contentId", content.contentId(), "sourceId", content.sourceId(),
                            "entityId", entity.id(), "title", entity.name()));
            count++;
        }
        for (MemoryFact fact : prepared.facts()) {
            String text = fact.subjectName() + " " + fact.predicate() + ": "
                    + (fact.objectText() == null || fact.objectText().isBlank()
                    ? nv(fact.value()) : fact.objectText());
            Map<String, String> meta = new LinkedHashMap<>();
            meta.put("contentId", content.contentId());
            meta.put("sourceId", content.sourceId());
            meta.put("factId", fact.id());
            meta.put("subjectId", fact.subjectId());
            meta.put("title", fact.subjectName() + " - " + fact.predicate());
            vectors.upsert(tenantId, "fact:" + fact.id(), RetrievalItemType.FACT, text,
                    embeddings.embed(text), meta);
            count++;
        }
        return new IndexResult(count, embeddings.modelId());
    }

    /** Convenience: extract + persist + index. */
    public KnowledgeResult process(String tenantId, NormalizedContent content) {
        KnowledgeValidator.ValidatedExtraction validated = extract(content);
        PersistedResult persisted = persist(tenantId, content, validated);
        IndexResult indexed = index(tenantId, content, validated);
        return new KnowledgeResult(content.contentId(), validated, persisted, indexed);
    }

    private PreparedKnowledge prepare(String tenantId, NormalizedContent content,
                                      KnowledgeValidator.ValidatedExtraction validated) {
        if (validated == null || validated.payload() == null) {
            return new PreparedKnowledge(List.of(), List.of(), List.of());
        }
        Map<String, String> entityIdsByCanonical = new LinkedHashMap<>();
        Map<String, String> entityNamesByCanonical = new LinkedHashMap<>();
        List<MemoryEntity> entities = new ArrayList<>();

        for (ExtractedEntity extracted : validated.payload().entities()) {
            String canonical = TextSupport.canonicalize(extracted.name());
            if (entityIdsByCanonical.containsKey(canonical)) {
                continue;
            }
            String id = existingEntityId(tenantId, canonical).orElseGet(
                    () -> Ids.deterministic(tenantId, "entity", canonical));
            entityIdsByCanonical.put(canonical, id);
            entityNamesByCanonical.put(canonical, extracted.name().strip());
            List<Evidence> evidence = evidenceOf(content, extracted.quote(), extracted.confidence());
            entities.add(new MemoryEntity(id, tenantId, extracted.name().strip(), canonical,
                    com.enterprise.memory.domain.model.EntityKind.fromString(extracted.kind()),
                    setOf(extracted.aliases()), mapOf(extracted.attributes()),
                    nvl(extracted.confidence(), 0.6), content.sourceId(), Instant.now(), evidence));
        }

        List<MemoryFact> facts = new ArrayList<>();
        for (ExtractedFact extracted : validated.payload().facts()) {
            String subjectCanonical = TextSupport.canonicalize(extracted.subject());
            String subjectId = entityIdsByCanonical.get(subjectCanonical);
            if (subjectId == null) {
                subjectId = existingEntityId(tenantId, subjectCanonical).orElseGet(
                        () -> Ids.deterministic(tenantId, "entity", subjectCanonical));
                entityIdsByCanonical.put(subjectCanonical, subjectId);
                entityNamesByCanonical.put(subjectCanonical, extracted.subject().strip());
            }
            String objectText = extracted.object() == null ? "" : extracted.object().strip();
            String objectEntityId = null;
            if (!objectText.isBlank()) {
                String objectCanonical = TextSupport.canonicalize(objectText);
                objectEntityId = entityIdsByCanonical.get(objectCanonical);
            }
            String discriminator = objectText.isBlank() ? nv(extracted.value(), "") : objectText;
            String id = Ids.deterministic(tenantId, "fact", subjectCanonical,
                    TextSupport.canonicalize(extracted.predicate()), TextSupport.canonicalize(discriminator));
            String subjectName = entityNamesByCanonical.getOrDefault(subjectCanonical, extracted.subject().strip());
            facts.add(new MemoryFact(id, tenantId, subjectId, subjectName, extracted.predicate().strip(),
                    com.enterprise.memory.domain.model.FactKind.fromString(extracted.kind()),
                    objectText, objectEntityId,
                    extracted.value() == null ? null : extracted.value().strip(),
                    null, null, nvl(extracted.confidence(), 0.6), content.sourceId(), Instant.now(),
                    evidenceOf(content, extracted.quote(), extracted.confidence())));
        }

        List<EntityRelation> relations = new ArrayList<>();
        for (ExtractedRelation extracted : validated.payload().relations()) {
            String fromCanonical = TextSupport.canonicalize(extracted.from());
            String toCanonical = TextSupport.canonicalize(extracted.to());
            String fromId = entityIdsByCanonical.get(fromCanonical);
            String toId = entityIdsByCanonical.get(toCanonical);
            if (fromId == null || toId == null) {
                continue;
            }
            String id = Ids.deterministic(tenantId, "relation", fromCanonical,
                    extracted.kind() == null ? "" : extracted.kind().strip().toLowerCase(Locale.ROOT), toCanonical);
            relations.add(new EntityRelation(id, tenantId, fromId,
                    entityNamesByCanonical.getOrDefault(fromCanonical, extracted.from().strip()), toId,
                    entityNamesByCanonical.getOrDefault(toCanonical, extracted.to().strip()),
                    com.enterprise.memory.domain.model.RelationKind.fromString(extracted.kind()),
                    nvl(extracted.confidence(), 0.6), evidenceOf(content, extracted.quote(), extracted.confidence()),
                    Instant.now()));
        }
        return new PreparedKnowledge(entities, facts, relations);
    }

    private Optional<String> existingEntityId(String tenantId, String canonical) {
        return knowledge.findEntityByCanonicalName(tenantId, canonical).map(MemoryEntity::id);
    }

    private static List<Evidence> evidenceOf(NormalizedContent content, String quote, Double confidence) {
        String safeQuote = quote == null ? "" : quote.strip();
        String locator = null;
        Integer charStart = null;
        Integer charEnd = null;
        if (!safeQuote.isBlank()) {
            for (Segment segment : effectiveSegments(content)) {
                String segText = segment.text();
                if (segText == null || segText.isBlank()) {
                    continue;
                }
                int pos = indexOfIgnoreCase(segText, safeQuote);
                if (pos >= 0) {
                    locator = segment.locator();
                    charStart = pos;
                    charEnd = pos + safeQuote.length();
                    break;
                }
            }
        }
        return List.of(new Evidence(content.sourceId(), content.contentId(), locator, safeQuote,
                charStart, charEnd, nvl(confidence, 0.6)));
    }

    private static List<Segment> effectiveSegments(NormalizedContent content) {
        if (content == null) {
            return List.of();
        }
        if (content.segments() != null && !content.segments().isEmpty()) {
            return content.segments();
        }
        if (content.text() == null || content.text().isBlank()) {
            return List.of();
        }
        return List.of(Segment.text(0, content.text()));
    }

    private static KnowledgeValidator.ValidatedExtraction mergeExtractions(List<KnowledgeValidator.ValidatedExtraction> parts) {
        if (parts == null || parts.isEmpty()) {
            return null;
        }
        if (parts.size() == 1) {
            return parts.get(0);
        }
        List<ExtractedEntity> entities = new ArrayList<>();
        List<ExtractedFact> facts = new ArrayList<>();
        List<ExtractedRelation> relations = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        String language = "und";
        StringBuilder summary = new StringBuilder();

        for (KnowledgeValidator.ValidatedExtraction part : parts) {
            if (part == null || part.payload() == null) {
                continue;
            }
            ExtractionPayload payload = part.payload();
            if ("und".equals(language) && payload.language() != null && !payload.language().isBlank()) {
                language = payload.language();
            }
            if (payload.summary() != null && !payload.summary().isBlank()) {
                if (summary.length() > 0) {
                    summary.append(" ");
                }
                if (summary.length() < 600) {
                    summary.append(payload.summary().strip());
                }
            }
            entities.addAll(payload.entities());
            facts.addAll(payload.facts());
            relations.addAll(payload.relations());
            warnings.addAll(part.warnings());
            violations.addAll(part.violations());
        }

        Map<String, ExtractedEntity> byCanonical = new LinkedHashMap<>();
        for (ExtractedEntity entity : entities) {
            if (entity == null || entity.name() == null || entity.name().isBlank()) {
                continue;
            }
            String canonical = TextSupport.canonicalize(entity.name());
            byCanonical.merge(canonical, entity, KnowledgeService::mergeEntities);
        }

        Map<String, ExtractedFact> factByKey = new LinkedHashMap<>();
        for (ExtractedFact fact : facts) {
            if (fact == null || fact.subject() == null || fact.predicate() == null) {
                continue;
            }
            String key = TextSupport.canonicalize(fact.subject()) + "|"
                    + TextSupport.canonicalize(fact.predicate()) + "|"
                    + TextSupport.canonicalize(nv(fact.object())) + "|"
                    + TextSupport.canonicalize(nv(fact.value()));
            factByKey.putIfAbsent(key, fact);
        }
        Map<String, ExtractedRelation> relByKey = new LinkedHashMap<>();
        for (ExtractedRelation rel : relations) {
            if (rel == null || rel.from() == null || rel.to() == null) {
                continue;
            }
            String key = TextSupport.canonicalize(rel.from()) + "|"
                    + TextSupport.canonicalize(rel.kind()) + "|"
                    + TextSupport.canonicalize(rel.to());
            relByKey.putIfAbsent(key, rel);
        }

        ExtractionPayload merged = new ExtractionPayload(
                language,
                summary.toString().strip(),
                new ArrayList<>(byCanonical.values()),
                new ArrayList<>(factByKey.values()),
                new ArrayList<>(relByKey.values()),
                List.copyOf(warnings));
        return new KnowledgeValidator.ValidatedExtraction(merged, warnings, violations);
    }

    private static int indexOfIgnoreCase(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return -1;
        }
        String h = haystack.toLowerCase(Locale.ROOT);
        String n = needle.toLowerCase(Locale.ROOT);
        return h.indexOf(n);
    }

    private static String nv(String value) {
        return value == null ? "" : value;
    }

    private static String nv(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static double nvl(Double value, double fallback) {
        return value == null ? fallback : Math.max(0.0, Math.min(1.0, value));
    }

    private static double nvl(Double value) {
        return value == null ? 0.0 : value;
    }

    private static java.util.Set<String> setOf(List<String> values) {
        if (values == null || values.isEmpty()) {
            return java.util.Set.of();
        }
        return java.util.Set.copyOf(values);
    }

    private static Map<String, String> mapOf(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        return Map.copyOf(values);
    }

    private static ExtractedEntity mergeEntities(ExtractedEntity a, ExtractedEntity b) {
        List<String> aliases = new ArrayList<>(a.aliases());
        if (!TextSupport.canonicalize(a.name()).equals(TextSupport.canonicalize(b.name()))
                && !aliases.contains(b.name())) {
            aliases.add(b.name());
        }
        aliases.addAll(b.aliases());
        Map<String, String> attributes = new LinkedHashMap<>(a.attributes());
        attributes.putAll(b.attributes());
        double confidence = Math.max(nvl(a.confidence()), nvl(b.confidence()));
        return new ExtractedEntity(a.name(), a.kind(), aliases.stream().distinct().toList(),
                attributes, confidence, a.quote() != null ? a.quote() : b.quote());
    }

    /** Extraction + persist + index result. */
    public record KnowledgeResult(
            String contentId,
            KnowledgeValidator.ValidatedExtraction extraction,
            PersistedResult persisted,
            IndexResult indexed) {

        public Map<String, Object> summary() {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.putAll(extraction == null ? Map.of() : extraction.summary());
            summary.put("persistedEntities", persisted == null ? 0 : persisted.entities());
            summary.put("persistedFacts", persisted == null ? 0 : persisted.facts());
            summary.put("persistedRelations", persisted == null ? 0 : persisted.relations());
            summary.put("indexedItems", indexed == null ? 0 : indexed.items());
            summary.put("embeddingModel", indexed == null ? "" : indexed.model());
            return summary;
        }
    }

    public record PersistedResult(int entities, int facts, int relations) {
    }

    public record IndexResult(int items, String model) {
    }

    private record PreparedKnowledge(
            List<MemoryEntity> entities,
            List<MemoryFact> facts,
            List<EntityRelation> relations) {
    }
}
