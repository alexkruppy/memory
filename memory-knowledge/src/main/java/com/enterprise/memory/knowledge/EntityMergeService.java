package com.enterprise.memory.knowledge;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.knowledge.ontology.Ontology;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Подтверждение и отклонение кандидатов на объединение дублей.
 * Синхронизирует реляционное хранилище, Neo4j/in-memory граф и векторный индекс.
 */
public class EntityMergeService {

    private static final int SCAN_ENTITY_LIMIT = 500;
    private static final double SCAN_THRESHOLD = 0.72;

    private final KnowledgeRepository knowledge;
    private final GraphPort graph;
    private final VectorIndexPort vectors;
    private final EmbeddingPort embeddings;
    private final Ontology ontology;

    public EntityMergeService(KnowledgeRepository knowledge, GraphPort graph,
                              VectorIndexPort vectors, EmbeddingPort embeddings) {
        this(knowledge, graph, vectors, embeddings, new Ontology());
    }

    public EntityMergeService(KnowledgeRepository knowledge, GraphPort graph,
                              VectorIndexPort vectors, EmbeddingPort embeddings, Ontology ontology) {
        this.knowledge = knowledge;
        this.graph = graph;
        this.vectors = vectors;
        this.embeddings = embeddings;
        this.ontology = ontology;
    }

    public List<EntityMergeCandidate> candidates(String tenantId, String status, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        return knowledge.findMergeCandidates(tenantId, status, safeLimit);
    }

    /**
     * Идемпотентный поиск вероятных дублей среди уже сохранённых сущностей.
     * Ничего не объединяет автоматически: спорные и даже уверенные пары попадают в очередь проверки.
     */
    public ScanResult scan(String tenantId) {
        List<MemoryEntity> entities = new ArrayList<>(knowledge.findEntities(tenantId, SCAN_ENTITY_LIMIT));
        entities.sort(Comparator.comparing(MemoryEntity::createdAt).thenComparing(MemoryEntity::id));
        List<EntityMergeCandidate> candidates = new ArrayList<>();
        Instant now = Instant.now();
        for (int i = 0; i < entities.size(); i++) {
            for (int j = i + 1; j < entities.size(); j++) {
                MemoryEntity older = entities.get(i);
                MemoryEntity newer = entities.get(j);
                if (!compatible(older, newer)) {
                    continue;
                }
                ScoredPair pair = scorePair(older, newer);
                if (pair == null || pair.score() < SCAN_THRESHOLD) {
                    continue;
                }
                MemoryEntity source;
                MemoryEntity target;
                if (pair.preferNewerAsTarget()) {
                    source = older;
                    target = newer;
                } else {
                    source = newer;
                    target = older;
                }
                String candidateId = Ids.deterministic(tenantId, "merge-candidate",
                        source.id().compareTo(target.id()) <= 0 ? source.id() + "|" + target.id()
                                : target.id() + "|" + source.id());
                candidates.add(new EntityMergeCandidate(
                        candidateId, tenantId, source.id(), source.name(), source.kind().name(),
                        target.id(), target.name(), target.kind().name(), round(pair.score()),
                        pair.reason(), EntityMergeCandidate.PENDING, now, null));
            }
        }
        if (!candidates.isEmpty()) {
            knowledge.saveMergeCandidates(tenantId, candidates);
        }
        return new ScanResult(entities.size(), candidates.size());
    }

    public EntityMergeCandidate approve(String tenantId, String candidateId) {
        EntityMergeCandidate candidate = candidate(tenantId, candidateId);
        if (EntityMergeCandidate.MERGED.equals(candidate.status())) {
            return candidate;
        }
        if (!EntityMergeCandidate.PENDING.equals(candidate.status())) {
            throw new MemoryException("MERGE_CANDIDATE_RESOLVED",
                    "Кандидат уже обработан: " + candidateId);
        }
        merge(tenantId, candidate.sourceEntityId(), candidate.targetEntityId());
        Instant now = Instant.now();
        knowledge.updateMergeCandidateStatus(tenantId, candidateId, EntityMergeCandidate.MERGED, now);
        return new EntityMergeCandidate(candidate.id(), candidate.tenantId(), candidate.sourceEntityId(),
                candidate.sourceName(), candidate.sourceKind(), candidate.targetEntityId(), candidate.targetName(),
                candidate.targetKind(), candidate.score(), candidate.reason(), EntityMergeCandidate.MERGED,
                candidate.createdAt(), now);
    }

    public EntityMergeCandidate reject(String tenantId, String candidateId) {
        EntityMergeCandidate candidate = candidate(tenantId, candidateId);
        if (EntityMergeCandidate.REJECTED.equals(candidate.status())) {
            return candidate;
        }
        if (!EntityMergeCandidate.PENDING.equals(candidate.status())) {
            throw new MemoryException("MERGE_CANDIDATE_RESOLVED",
                    "Кандидат уже объединён: " + candidateId);
        }
        Instant now = Instant.now();
        knowledge.updateMergeCandidateStatus(tenantId, candidateId, EntityMergeCandidate.REJECTED, now);
        return new EntityMergeCandidate(candidate.id(), candidate.tenantId(), candidate.sourceEntityId(),
                candidate.sourceName(), candidate.sourceKind(), candidate.targetEntityId(), candidate.targetName(),
                candidate.targetKind(), candidate.score(), candidate.reason(), EntityMergeCandidate.REJECTED,
                candidate.createdAt(), now);
    }

    /** Прямое объединение source в target, например для миграции уже существующих дублей. */
    public MemoryEntity merge(String tenantId, String sourceEntityId, String targetEntityId) {
        if (sourceEntityId == null || targetEntityId == null || sourceEntityId.isBlank() || targetEntityId.isBlank()) {
            throw new MemoryException("VALIDATION_FAILED", "Не указаны исходная и целевая сущности");
        }
        if (sourceEntityId.equals(targetEntityId)) {
            throw new MemoryException("VALIDATION_FAILED", "Нельзя объединить сущность саму с собой");
        }
        List<MemoryFact> sourceFactsBefore = knowledge.findFactsByEntity(tenantId, sourceEntityId);
        Set<String> sourceFactIds = new LinkedHashSet<>();
        for (MemoryFact fact : sourceFactsBefore) {
            sourceFactIds.add(fact.id());
        }
        Set<String> targetFactIdsBefore = new LinkedHashSet<>();
        for (MemoryFact fact : knowledge.findFactsByEntity(tenantId, targetEntityId)) {
            targetFactIdsBefore.add(fact.id());
        }
        Optional<MemoryEntity> mergedOpt = knowledge.mergeEntities(tenantId, sourceEntityId, targetEntityId);
        if (mergedOpt.isEmpty()) {
            throw new MemoryException("ENTITY_NOT_FOUND",
                    "Сущность для объединения не найдена: " + sourceEntityId + " → " + targetEntityId);
        }
        MemoryEntity merged = mergedOpt.get();
        MemoryEntity enriched = enrichWithOntology(merged);
        if (!enriched.equals(merged)) {
            knowledge.saveEntities(tenantId, List.of(enriched));
            merged = enriched;
        }
        graph.deleteEntity(tenantId, sourceEntityId);
        graph.upsertEntity(tenantId, merged);
        for (EntityRelation relation : knowledge.findRelationsByEntity(tenantId, targetEntityId)) {
            graph.upsertRelation(tenantId, relation);
        }
        vectors.delete(tenantId, "entity:" + sourceEntityId);
        upsertEntityVector(tenantId, merged);
        for (String oldFactId : sourceFactIds) {
            vectors.delete(tenantId, "fact:" + oldFactId);
        }
        for (MemoryFact fact : knowledge.findFactsByEntity(tenantId, targetEntityId)) {
            if (sourceFactIds.contains(fact.id()) || !targetFactIdsBefore.contains(fact.id())) {
                upsertFactVector(tenantId, fact);
            }
        }
        return merged;
    }

    private void upsertFactVector(String tenantId, MemoryFact fact) {
        String text = fact.subjectName() + " " + fact.predicate() + ": "
                + (fact.objectText() == null || fact.objectText().isBlank()
                ? nvl(fact.value()) : fact.objectText());
        Map<String, String> meta = new LinkedHashMap<>();
        String contentId = "";
        String sourceId = nvl(fact.sourceId());
        if (!fact.evidence().isEmpty()) {
            var evidence = fact.evidence().get(0);
            contentId = nvl(evidence.contentId());
            if (evidence.sourceId() != null && !evidence.sourceId().isBlank()) {
                sourceId = evidence.sourceId();
            }
        }
        meta.put("contentId", contentId);
        meta.put("sourceId", sourceId);
        meta.put("factId", fact.id());
        meta.put("subjectId", fact.subjectId());
        meta.put("title", fact.subjectName() + " - " + fact.predicate());
        vectors.upsert(tenantId, "fact:" + fact.id(), RetrievalItemType.FACT, text,
                embeddings.embed(text), meta);
    }

    private MemoryEntity enrichWithOntology(MemoryEntity entity) {
        Optional<Ontology.OntologyTerm> term = ontology.findTerm(entity.name());
        if (term.isEmpty()) {
            for (String alias : entity.aliases()) {
                term = ontology.findTerm(alias);
                if (term.isPresent()) {
                    break;
                }
            }
        }
        if (term.isEmpty()) {
            return entity;
        }
        Ontology.OntologyTerm found = term.get();
        Map<String, String> attributes = new LinkedHashMap<>(entity.attributes());
        attributes.putAll(ontology.metadata(found.classId(), found.canonical()));
        EntityKind kind = entity.kind() == EntityKind.OTHER ? found.kind() : entity.kind();
        if (kind == entity.kind() && attributes.equals(entity.attributes())) {
            return entity;
        }
        return new MemoryEntity(entity.id(), entity.tenantId(), entity.name(), entity.canonicalName(),
                kind, entity.aliases(), Map.copyOf(attributes), entity.confidence(),
                entity.sourceId(), entity.createdAt(), entity.evidence());
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private void upsertEntityVector(String tenantId, MemoryEntity entity) {
        String ontologyLabel = entity.attributes().getOrDefault(Ontology.ATTR_LABEL, "");
        String text = entity.name()
                + (entity.aliases().isEmpty() ? "" : " " + String.join(", ", entity.aliases()))
                + (ontologyLabel.isBlank() ? "" : " — " + ontologyLabel)
                + " (" + entity.kind() + ")";
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("entityId", entity.id());
        meta.put("title", entity.name());
        if (entity.attributes().containsKey(Ontology.ATTR_CLASS)) {
            meta.put("ontologyClass", entity.attributes().get(Ontology.ATTR_CLASS));
            meta.put("ontologyLabel", ontologyLabel);
        }
        vectors.upsert(tenantId, "entity:" + entity.id(), RetrievalItemType.ENTITY, text,
                embeddings.embed(text), meta);
    }

    private EntityMergeCandidate candidate(String tenantId, String candidateId) {
        return knowledge.findMergeCandidate(tenantId, candidateId)
                .orElseThrow(() -> new MemoryException("MERGE_CANDIDATE_NOT_FOUND",
                        "Кандидат на объединение не найден: " + candidateId));
    }

    private boolean compatible(MemoryEntity left, MemoryEntity right) {
        if (left.kind() == right.kind() || left.kind() == EntityKind.OTHER || right.kind() == EntityKind.OTHER) {
            return true;
        }
        String leftClass = left.attributes().get(Ontology.ATTR_CLASS);
        String rightClass = right.attributes().get(Ontology.ATTR_CLASS);
        return leftClass != null && rightClass != null
                && ontology.compatible(left.kind(), leftClass, right.kind(), rightClass);
    }

    private ScoredPair scorePair(MemoryEntity left, MemoryEntity right) {
        Optional<Ontology.OntologyTerm> leftTerm = ontology.findTerm(left.name());
        Optional<Ontology.OntologyTerm> rightTerm = ontology.findTerm(right.name());
        if (leftTerm.isPresent() && rightTerm.isPresent()
                && Ontology.normalize(leftTerm.get().canonical()).equals(Ontology.normalize(rightTerm.get().canonical()))) {
            String canonical = Ontology.normalize(leftTerm.get().canonical());
            boolean leftCanonical = canonical.equals(Ontology.normalize(left.name()));
            boolean rightCanonical = canonical.equals(Ontology.normalize(right.name()));
            boolean preferNewerAsTarget = rightCanonical && !leftCanonical;
            MemoryEntity source = preferNewerAsTarget ? left : right;
            MemoryEntity target = preferNewerAsTarget ? right : left;
            return new ScoredPair(1.0, "онтология: «" + source.name() + "» → «" + target.name() + "»",
                    preferNewerAsTarget);
        }
        List<String> leftKeys = keys(left);
        List<String> rightKeys = keys(right);
        double bestScore = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (String a : leftKeys) {
            for (String b : rightKeys) {
                int maxLen = Math.max(a.length(), b.length());
                int minLen = Math.min(a.length(), b.length());
                if (minLen < 4) {
                    continue;
                }
                int distance = EntityResolver.damerauLevenshtein(a, b);
                double score = 1.0 - (double) distance / maxLen;
                if (score > bestScore) {
                    bestScore = score;
                    bestDistance = distance;
                }
            }
        }
        if (bestScore < 0 || bestDistance > 2 || bestScore < SCAN_THRESHOLD) {
            return null;
        }
        // Для уже существующих пар целевую сущность выбираем как более старую/уверенную.
        boolean preferNewer = right.confidence() > left.confidence() + 0.15;
        MemoryEntity source = preferNewer ? left : right;
        MemoryEntity target = preferNewer ? right : left;
        return new ScoredPair(bestScore, "Левенштейн " + bestDistance + ", сходство "
                + Math.round(bestScore * 100) + "%: «" + source.name() + "» ↔ «" + target.name() + "»",
                preferNewer);
    }

    private static List<String> keys(MemoryEntity entity) {
        Set<String> values = new LinkedHashSet<>();
        values.add(Ontology.normalize(entity.name()));
        values.add(Ontology.normalize(entity.canonicalName()));
        for (String alias : entity.aliases()) {
            values.add(Ontology.normalize(alias));
        }
        return values.stream().filter(v -> v != null && v.length() >= 4).toList();
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private record ScoredPair(double score, String reason, boolean preferNewerAsTarget) {
    }

    public record ScanResult(int entitiesScanned, int candidatesFound) {
    }
}
