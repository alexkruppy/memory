package com.enterprise.memory.knowledge;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.NormalizedContent;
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
 * Сервис знаний: превращает нормализованный контент в проверенные сущности, факты и связи,
 * сохраняет их в хранилище знаний, синхронизирует граф и векторный индекс.
 *
 * <p>Три операции соответствуют шагам конвейера:
 * <ul>
 *   <li>{@link #extract} — интерпретация (INTERPRET);</li>
 *   <li>{@link #persist} — сохранение знаний + граф (PERSIST);</li>
 *   <li>{@link #index} — векторная индексация контента и знаний (INDEX).</li>
 * </ul>
 * Идентификаторы детерминированы от содержимого: повторная обработка не плодит дубликаты,
 * репозитории выполняют upsert.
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

    /** Шаг INTERPRET: извлечь и провалидировать структуру знаний из контента. */
    public KnowledgeValidator.ValidatedExtraction extract(NormalizedContent content) {
        return interpreter.extract(content.sourceId(), content.sourceType(), content.title(),
                content.text(), content.language());
    }

    /** Шаг PERSIST: сохранить сущности/факты/связи и отразить их в графе. */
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

    /** Шаг INDEX: векторизовать контент, сущности и факты. */
    public IndexResult index(String tenantId, NormalizedContent content,
                             KnowledgeValidator.ValidatedExtraction validated) {
        PreparedKnowledge prepared = prepare(tenantId, content, validated);
        int count = 0;

        if (!content.text().isBlank()) {
            vectors.upsert(tenantId, "content:" + content.contentId(), RetrievalItemType.CONTENT,
                    content.title() + ". " + content.text(), embeddings.embed(content.text()),
                    Map.of("contentId", content.contentId(), "sourceId", content.sourceId(),
                            "title", content.title() == null ? "" : content.title()));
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
            vectors.upsert(tenantId, "fact:" + fact.id(), RetrievalItemType.FACT, text,
                    embeddings.embed(text),
                    Map.of("contentId", content.contentId(), "sourceId", content.sourceId(),
                            "factId", fact.id(), "subjectId", fact.subjectId(),
                            "title", fact.subjectName() + " — " + fact.predicate()));
            count++;
        }
        return new IndexResult(count, embeddings.modelId());
    }

    /** Сквозной сценарий: интерпретация + сохранение + индексация одним вызовом. */
    public KnowledgeResult process(String tenantId, NormalizedContent content) {
        KnowledgeValidator.ValidatedExtraction validated = extract(content);
        PersistedResult persisted = persist(tenantId, content, validated);
        IndexResult indexed = index(tenantId, content, validated);
        return new KnowledgeResult(content.contentId(), validated, persisted, indexed);
    }

    private PreparedKnowledge prepare(String tenantId, NormalizedContent content,
                                      KnowledgeValidator.ValidatedExtraction validated) {
        Map<String, String> entityIdsByCanonical = new LinkedHashMap<>();
        Map<String, String> entityNamesByCanonical = new LinkedHashMap<>();
        List<MemoryEntity> entities = new ArrayList<>();

        for (ExtractedEntity extracted : validated.payload().entities()) {
            String canonical = TextSupport.canonicalize(extracted.name());
            if (entityIdsByCanonical.containsKey(canonical)) {
                continue; // каноническое имя уже обработано в этой партии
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
        return List.of(Evidence.of(content.sourceId(), content.contentId(), safeQuote,
                nvl(confidence, 0.6)));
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

    /** Итог обработки одного контента. */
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

    /** Количество сохранённых знаний. */
    public record PersistedResult(int entities, int facts, int relations) {
    }

    /** Количество векторизованных элементов. */
    public record IndexResult(int items, String model) {
    }

    private record PreparedKnowledge(
            List<MemoryEntity> entities,
            List<MemoryFact> facts,
            List<EntityRelation> relations) {
    }
}