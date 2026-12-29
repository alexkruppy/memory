package com.enterprise.memory.knowledge;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityAlias;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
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
import com.enterprise.memory.knowledge.ontology.Ontology;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
    private final EntityResolver resolver;
    private final SimpleFactFallbackExtractor fallbackExtractor;

    /** Совместимый конструктор: используется тестами и локальными сценариями со встроенной онтологией. */
    public KnowledgeService(AiInterpreter interpreter, KnowledgeRepository knowledge, GraphPort graph,
                            VectorIndexPort vectors, EmbeddingPort embeddings) {
        this(interpreter, knowledge, graph, vectors, embeddings,
                new EntityResolver(knowledge, new Ontology()));
    }

    public KnowledgeService(AiInterpreter interpreter, KnowledgeRepository knowledge, GraphPort graph,
                            VectorIndexPort vectors, EmbeddingPort embeddings, EntityResolver resolver) {
        this.interpreter = interpreter;
        this.knowledge = knowledge;
        this.graph = graph;
        this.vectors = vectors;
        this.embeddings = embeddings;
        this.resolver = resolver;
        this.fallbackExtractor = new SimpleFactFallbackExtractor(knowledge, resolver.ontology());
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
            KnowledgeValidator.ValidatedExtraction extracted = interpreter.extract(
                    content.sourceId(), content.sourceType(), content.title(), text, content.language());
            return applyFallbackIfNeeded(content, text, extracted);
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
                parts.add(applyFallbackIfNeeded(content, text, part));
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
            KnowledgeValidator.ValidatedExtraction extracted = interpreter.extract(
                    content.sourceId(), content.sourceType(), content.title(), content.text(), content.language());
            return applyFallbackIfNeeded(content, content.text(), extracted);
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

    /**
     * Если LLM вернула валидный JSON без фактов, пробуем детерминированно разобрать
     * простые предложения по известным сущностям/онтологии. Fallback не создаёт
     * связи по соседству слов: он добавляет только факт с дословной цитатой, а
     * RELATED_TO затем выводится из этого факта в {@link #prepare}.
     */
    private KnowledgeValidator.ValidatedExtraction applyFallbackIfNeeded(NormalizedContent content, String text,
                                                                          KnowledgeValidator.ValidatedExtraction original) {
        if (original != null && original.payload() != null && !original.payload().facts().isEmpty()) {
            return original;
        }
        ExtractionPayload fallbackPayload = fallbackExtractor.extract(
                content.tenantId(), text, original == null ? null : original.payload(), content.language());
        if (fallbackPayload == null || fallbackPayload.facts().isEmpty()) {
            return original;
        }
        KnowledgeValidator.ValidatedExtraction fallbackValidated = new KnowledgeValidator.ValidatedExtraction(
                fallbackPayload, List.of(), List.of());
        KnowledgeValidator.ValidatedExtraction merged = original == null || original.payload() == null
                ? fallbackValidated
                : mergeExtractions(List.of(original, fallbackValidated));
        if (merged == null) {
            return original;
        }
        List<String> warnings = new ArrayList<>(merged.warnings());
        warnings.add("LLM не извлекла факты; применён детерминированный разбор простых предложений");
        return new KnowledgeValidator.ValidatedExtraction(merged.payload(), List.copyOf(warnings), merged.violations());
    }

    /** PERSIST: save entities/facts/relations and update graph. */
    public PersistedResult persist(String tenantId, NormalizedContent content,
                                   KnowledgeValidator.ValidatedExtraction validated) {
        PreparedKnowledge prepared = prepare(tenantId, content, validated);
        knowledge.saveEntities(tenantId, prepared.entities());
        knowledge.saveFacts(tenantId, prepared.facts());
        knowledge.saveRelations(tenantId, prepared.relations());
        if (!prepared.aliases().isEmpty()) {
            knowledge.saveEntityAliases(tenantId, prepared.aliases());
        }
        if (!prepared.mergeCandidates().isEmpty()) {
            knowledge.saveMergeCandidates(tenantId, prepared.mergeCandidates());
        }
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
            String ontologyLabel = entity.attributes().getOrDefault(Ontology.ATTR_LABEL, "");
            String text = entity.name()
                    + (entity.aliases().isEmpty() ? "" : " " + String.join(", ", entity.aliases()))
                    + (ontologyLabel.isBlank() ? "" : " — " + ontologyLabel)
                    + " (" + entity.kind() + ")";
            Map<String, String> meta = new LinkedHashMap<>();
            meta.put("contentId", content.contentId());
            meta.put("sourceId", content.sourceId());
            meta.put("entityId", entity.id());
            meta.put("title", entity.name());
            if (entity.attributes().containsKey(Ontology.ATTR_CLASS)) {
                meta.put("ontologyClass", entity.attributes().get(Ontology.ATTR_CLASS));
                meta.put("ontologyLabel", ontologyLabel);
            }
            vectors.upsert(tenantId, "entity:" + entity.id(), RetrievalItemType.ENTITY, text,
                    embeddings.embed(text), meta);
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
            return new PreparedKnowledge(List.of(), List.of(), List.of(), List.of(), List.of());
        }
        Map<String, ResolvedRef> refsByKey = new LinkedHashMap<>();
        Map<String, MemoryEntity> entitiesById = new LinkedHashMap<>();
        Map<String, EntityAlias> aliasesById = new LinkedHashMap<>();
        Map<String, EntityMergeCandidate> candidatesById = new LinkedHashMap<>();

        for (ExtractedEntity extracted : normalizeQuantifiedEntities(validated.payload().entities())) {
            if (extracted == null || extracted.name() == null || extracted.name().isBlank()) {
                continue;
            }
            String rawKey = TextSupport.canonicalize(extracted.name());
            if (refsByKey.containsKey(rawKey)) {
                continue;
            }
            EntityResolver.Resolution resolution = resolver.resolve(
                    tenantId, extracted, content.sourceId(), content.text());
            MemoryEntity existing = resolution.existing();
            LinkedHashSet<String> aliases = new LinkedHashSet<>();
            Map<String, String> attributes = new LinkedHashMap<>();
            List<Evidence> evidence = new ArrayList<>();
            if (existing != null) {
                aliases.addAll(existing.aliases());
                attributes.putAll(existing.attributes());
                evidence.addAll(existing.evidence());
            }
            aliases.addAll(resolution.newAliases());
            attributes.putAll(extracted.attributes());
            attributes.putAll(resolution.ontologyAttributes());
            List<Evidence> newEvidence = evidenceOf(content, extracted.quote(), extracted.confidence());
            LinkedHashSet<Evidence> mergedEvidence = new LinkedHashSet<>(evidence);
            mergedEvidence.addAll(newEvidence);

            EntityKind kind = resolution.kind();
            if (existing != null && existing.kind() != EntityKind.OTHER && kind == EntityKind.OTHER) {
                kind = existing.kind();
            }
            String entityName = existing != null ? existing.name() : resolution.name();
            String entityCanonical = existing != null ? existing.canonicalName() : resolution.canonicalName();
            MemoryEntity entity = new MemoryEntity(
                    resolution.entityId(), tenantId, entityName, entityCanonical, kind,
                    aliases, attributes,
                    Math.max(existing != null ? existing.confidence() : 0.0, resolution.confidence()),
                    existing != null && existing.sourceId() != null ? existing.sourceId() : content.sourceId(),
                    existing != null && existing.createdAt() != null ? existing.createdAt() : Instant.now(),
                    List.copyOf(mergedEvidence));
            MemoryEntity prior = entitiesById.get(entity.id());
            if (prior != null) {
                entity = mergeMemoryEntities(prior, entity);
            }
            entitiesById.put(entity.id(), entity);

            ResolvedRef ref = new ResolvedRef(entity.id(), entity.name(), entity.canonicalName());
            registerRef(refsByKey, rawKey, ref, false);
            registerRef(refsByKey, TextSupport.canonicalize(extracted.name()), ref, true);
            registerRef(refsByKey, resolution.rawCanonical(), ref, true);
            registerRef(refsByKey, resolution.canonicalName(), ref, true);
            registerRef(refsByKey, TextSupport.canonicalize(resolution.name()), ref, true);
            if (existing != null) {
                registerRef(refsByKey, TextSupport.canonicalize(existing.name()), ref, true);
                registerRef(refsByKey, existing.canonicalName(), ref, true);
            }
            for (String alias : aliases) {
                registerRef(refsByKey, TextSupport.canonicalize(alias), ref, true);
            }
            for (EntityAlias alias : resolution.aliasesToSave()) {
                aliasesById.putIfAbsent(alias.id(), alias);
            }
            if (resolution.mergeCandidate() != null) {
                candidatesById.putIfAbsent(resolution.mergeCandidate().id(), resolution.mergeCandidate());
            }
        }

        enrichQuantifiedAliases(tenantId, content, entitiesById, refsByKey, aliasesById);
        List<MemoryEntity> entities = new ArrayList<>(entitiesById.values());
        List<MemoryFact> facts = new ArrayList<>();
        List<FactLink> factLinks = new ArrayList<>();
        for (ExtractedFact extracted : validated.payload().facts()) {
            if (extracted == null || extracted.subject() == null || extracted.predicate() == null) {
                continue;
            }
            String subjectKey = TextSupport.canonicalize(extracted.subject());
            ResolvedRef subjectRef = lookupRef(refsByKey, subjectKey, extracted.subject());
            if (subjectRef == null) {
                subjectRef = lookupQuantifiedRef(refsByKey, extracted.subject());
            }
            if (subjectRef == null) {
                EntityResolver.Resolution resolution = resolver.resolveName(
                        tenantId, extracted.subject(), content.sourceId());
                subjectRef = new ResolvedRef(resolution.entityId(), resolution.name(), resolution.canonicalName());
                registerRef(refsByKey, subjectKey, subjectRef, true);
                for (EntityAlias alias : resolution.aliasesToSave()) {
                    aliasesById.putIfAbsent(alias.id(), alias);
                }
            }
            String objectText = extracted.object() == null ? "" : extracted.object().strip();
            ResolvedRef objectRef = lookupObjectRef(refsByKey, objectText);
            String objectEntityId = objectRef == null ? null : objectRef.id();
            String predicate = extracted.predicate().strip();
            String discriminator = objectText.isBlank() ? nv(extracted.value(), "") : objectText;
            String id = Ids.deterministic(tenantId, "fact", subjectRef.canonical(),
                    TextSupport.canonicalize(predicate), TextSupport.canonicalize(discriminator));
            MemoryFact fact = new MemoryFact(id, tenantId, subjectRef.id(), subjectRef.name(), predicate,
                    com.enterprise.memory.domain.model.FactKind.fromString(extracted.kind()),
                    objectText, objectEntityId,
                    extracted.value() == null ? null : extracted.value().strip(),
                    null, null, nvl(extracted.confidence(), 0.6), content.sourceId(), Instant.now(),
                    evidenceOf(content, extracted.quote(), extracted.confidence()));
            facts.add(fact);
            if (objectRef != null && !subjectRef.id().equals(objectRef.id())) {
                factLinks.add(new FactLink(subjectRef, objectRef, fact));
            }
        }

        Map<String, EntityRelation> relationsById = new LinkedHashMap<>();
        Set<String> connectedPairs = new HashSet<>();
        for (ExtractedRelation extracted : validated.payload().relations()) {
            if (extracted == null || extracted.from() == null || extracted.to() == null) {
                continue;
            }
            ResolvedRef fromRef = lookupRef(refsByKey, TextSupport.canonicalize(extracted.from()), extracted.from());
            if (fromRef == null) {
                fromRef = lookupQuantifiedRef(refsByKey, extracted.from());
            }
            ResolvedRef toRef = lookupRef(refsByKey, TextSupport.canonicalize(extracted.to()), extracted.to());
            if (toRef == null) {
                toRef = lookupQuantifiedRef(refsByKey, extracted.to());
            }
            if (fromRef == null || toRef == null || fromRef.id().equals(toRef.id())) {
                continue;
            }
            String kind = extracted.kind() == null ? "" : extracted.kind().strip().toLowerCase(Locale.ROOT);
            String id = Ids.deterministic(tenantId, "relation", fromRef.canonical(), kind, toRef.canonical());
            EntityRelation relation = new EntityRelation(id, tenantId, fromRef.id(), fromRef.name(),
                    toRef.id(), toRef.name(),
                    com.enterprise.memory.domain.model.RelationKind.fromString(extracted.kind()),
                    nvl(extracted.confidence(), 0.6), evidenceOf(content, extracted.quote(), extracted.confidence()),
                    Instant.now());
            relationsById.putIfAbsent(id, relation);
            connectedPairs.add(pairKey(fromRef.id(), toRef.id()));
        }
        for (FactLink link : factLinks) {
            if (connectedPairs.contains(pairKey(link.from().id(), link.to().id()))) {
                continue;
            }
            String id = Ids.deterministic(tenantId, "relation", link.from().canonical(),
                    "related_to", link.to().canonical());
            EntityRelation relation = new EntityRelation(id, tenantId, link.from().id(), link.from().name(),
                    link.to().id(), link.to().name(),
                    com.enterprise.memory.domain.model.RelationKind.RELATED_TO,
                    link.fact().confidence(), link.fact().evidence(), link.fact().createdAt());
            relationsById.putIfAbsent(id, relation);
            connectedPairs.add(pairKey(link.from().id(), link.to().id()));
        }
        List<EntityRelation> relations = new ArrayList<>(relationsById.values());
        return new PreparedKnowledge(entities, facts, relations,
                List.copyOf(aliasesById.values()), List.copyOf(candidatesById.values()));
    }

    /**
     * Даже если LLM уже вернула каноническое «люди» вместо «большинство людей»,
     * сохраняем исходную количественную форму из текста как алиас, чтобы будущие
     * запросы и повторная обработка находили ту же сущность. Неоднозначные
     * совпадения по стемам пропускаем.
     */
    private static void enrichQuantifiedAliases(String tenantId, NormalizedContent content,
                                                Map<String, MemoryEntity> entitiesById,
                                                Map<String, ResolvedRef> refsByKey,
                                                Map<String, EntityAlias> aliasesById) {
        String text = content == null ? null : content.text();
        if (text == null || text.isBlank() || entitiesById.isEmpty()) {
            return;
        }
        Map<String, List<MemoryEntity>> entitiesByStemKey = new LinkedHashMap<>();
        int maxCoreTokens = 0;
        for (MemoryEntity entity : entitiesById.values()) {
            List<String> entityTokens = LexicalStems.tokens(entity.name());
            if (entityTokens.isEmpty() || entityTokens.size() > 4
                    || entityTokens.stream().anyMatch(token -> LexicalStems.stem(token).length() < 2)) {
                continue;
            }
            entitiesByStemKey.computeIfAbsent(stemKey(entityTokens), key -> new ArrayList<>()).add(entity);
            maxCoreTokens = Math.max(maxCoreTokens, entityTokens.size());
        }
        if (entitiesByStemKey.isEmpty()) {
            return;
        }

        List<String> tokens = LexicalStems.tokens(text);
        for (int i = 0; i < tokens.size(); i++) {
            int prefixEnd = QuantifierNormalizer.consumePrefix(tokens, i, tokens.size());
            if (prefixEnd == i || prefixEnd >= tokens.size()) {
                continue;
            }
            for (int coreEnd = prefixEnd + 1;
                 coreEnd <= Math.min(tokens.size(), prefixEnd + maxCoreTokens); coreEnd++) {
                List<String> core = tokens.subList(prefixEnd, coreEnd);
                if (core.stream().anyMatch(token -> LexicalStems.stem(token).length() < 2)) {
                    break;
                }
                List<MemoryEntity> matches = entitiesByStemKey.get(stemKey(core));
                if (matches == null) {
                    continue;
                }
                List<MemoryEntity> unique = matches.stream()
                        .collect(java.util.stream.Collectors.toMap(MemoryEntity::id, e -> e,
                                (left, right) -> left, LinkedHashMap::new))
                        .values().stream().toList();
                if (unique.size() != 1) {
                    continue;
                }
                MemoryEntity entity = unique.get(0);
                String alias = String.join(" ", tokens.subList(i, coreEnd));
                String normalizedAlias = Ontology.normalize(alias);
                if (normalizedAlias.isBlank()
                        || normalizedAlias.equals(Ontology.normalize(entity.name()))
                        || normalizedAlias.equals(Ontology.normalize(entity.canonicalName()))) {
                    i = coreEnd - 1;
                    break;
                }
                LinkedHashSet<String> aliases = new LinkedHashSet<>(entity.aliases());
                if (aliases.add(alias.strip())) {
                    MemoryEntity updated = new MemoryEntity(entity.id(), entity.tenantId(), entity.name(),
                            entity.canonicalName(), entity.kind(), aliases, entity.attributes(),
                            entity.confidence(), entity.sourceId(), entity.createdAt(), entity.evidence());
                    entitiesById.put(updated.id(), updated);
                    ResolvedRef ref = new ResolvedRef(updated.id(), updated.name(), updated.canonicalName());
                    registerRef(refsByKey, TextSupport.canonicalize(alias), ref, true);
                    EntityAlias record = new EntityAlias(
                            Ids.deterministic(tenantId, "entity-alias", updated.id(), normalizedAlias),
                            tenantId, updated.id(), alias.strip(), normalizedAlias, content.sourceId(),
                            updated.confidence(), Instant.now());
                    aliasesById.putIfAbsent(record.id(), record);
                }
                i = coreEnd - 1;
                break;
            }
        }
    }

    private static String stemKey(List<String> tokens) {
        StringBuilder key = new StringBuilder();
        for (String token : tokens) {
            if (key.length() > 0) {
                key.append('|');
            }
            key.append(LexicalStems.stem(token));
        }
        return key.toString();
    }

    /**
     * Если LLM всё же вернула и «большинство людей», и «люди» в одном ответе,
     * сводим количественную группу к уже присутствующей в payload сущности по стемам,
     * сохраняя исходную форму как алиас. Неоднозначные совпадения не объединяем.
     */
    private static List<ExtractedEntity> normalizeQuantifiedEntities(List<ExtractedEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        List<ExtractedEntity> result = new ArrayList<>(entities.size());
        for (int i = 0; i < entities.size(); i++) {
            ExtractedEntity entity = entities.get(i);
            if (entity == null || entity.name() == null || entity.name().isBlank()) {
                result.add(entity);
                continue;
            }
            Optional<String> core = QuantifierNormalizer.corePhrase(entity.name());
            if (core.isEmpty()) {
                result.add(entity);
                continue;
            }
            ExtractedEntity equivalent = findExtractedByStem(entities, core.get(), i);
            if (equivalent == null) {
                result.add(entity);
                continue;
            }
            LinkedHashSet<String> aliases = new LinkedHashSet<>(equivalent.aliases());
            if (!TextSupport.canonicalize(entity.name()).equals(TextSupport.canonicalize(equivalent.name()))) {
                aliases.add(entity.name());
            }
            aliases.addAll(entity.aliases());
            Map<String, String> attributes = new LinkedHashMap<>(equivalent.attributes());
            attributes.putAll(entity.attributes());
            result.add(new ExtractedEntity(equivalent.name(), equivalent.kind(),
                    List.copyOf(aliases), Map.copyOf(attributes),
                    Math.max(nvl(equivalent.confidence()), nvl(entity.confidence())),
                    entity.quote() != null ? entity.quote() : equivalent.quote()));
        }
        Map<String, ExtractedEntity> coalesced = new LinkedHashMap<>();
        for (ExtractedEntity entity : result) {
            if (entity == null || entity.name() == null || entity.name().isBlank()) {
                continue;
            }
            String key = TextSupport.canonicalize(entity.name());
            ExtractedEntity prior = coalesced.get(key);
            if (prior == null) {
                coalesced.put(key, entity);
                continue;
            }
            LinkedHashSet<String> aliases = new LinkedHashSet<>(prior.aliases());
            aliases.addAll(entity.aliases());
            Map<String, String> attributes = new LinkedHashMap<>(prior.attributes());
            attributes.putAll(entity.attributes());
            EntityKind kind = EntityKind.fromString(prior.kind());
            EntityKind otherKind = EntityKind.fromString(entity.kind());
            if (kind == EntityKind.OTHER && otherKind != EntityKind.OTHER) {
                kind = otherKind;
            }
            coalesced.put(key, new ExtractedEntity(prior.name(), kind.name(),
                    List.copyOf(aliases), Map.copyOf(attributes),
                    Math.max(nvl(prior.confidence()), nvl(entity.confidence())),
                    prior.quote() != null ? prior.quote() : entity.quote()));
        }
        return new ArrayList<>(coalesced.values());
    }

    private static ExtractedEntity findExtractedByStem(List<ExtractedEntity> entities, String core, int excludeIndex) {
        List<String> coreTokens = LexicalStems.tokens(core);
        if (coreTokens.isEmpty()) {
            return null;
        }
        List<String> coreStems = coreTokens.stream().map(LexicalStems::stem).toList();
        if (coreStems.stream().anyMatch(stem -> stem.length() < 2)) {
            return null;
        }
        Map<String, ExtractedEntity> matches = new LinkedHashMap<>();
        for (int i = 0; i < entities.size(); i++) {
            if (i == excludeIndex) {
                continue;
            }
            ExtractedEntity entity = entities.get(i);
            if (entity == null || entity.name() == null || entity.name().isBlank()) {
                continue;
            }
            List<String> tokens = LexicalStems.tokens(entity.name());
            if (tokens.size() != coreTokens.size()) {
                continue;
            }
            boolean same = true;
            for (int j = 0; j < coreTokens.size(); j++) {
                if (!LexicalStems.stem(tokens.get(j)).equals(coreStems.get(j))) {
                    same = false;
                    break;
                }
            }
            if (same) {
                matches.putIfAbsent(TextSupport.canonicalize(entity.name()), entity);
            }
        }
        return matches.size() == 1 ? matches.values().iterator().next() : null;
    }

    private static void registerRef(Map<String, ResolvedRef> refs, String key, ResolvedRef ref, boolean keepFirst) {
        if (key == null || key.isBlank()) {
            return;
        }
        if (keepFirst) {
            refs.putIfAbsent(key, ref);
        } else {
            refs.put(key, ref);
        }
    }

    private static ResolvedRef lookupRef(Map<String, ResolvedRef> refs, String canonicalKey, String raw) {
        ResolvedRef ref = refs.get(canonicalKey);
        if (ref != null) {
            return ref;
        }
        return refs.get(TextSupport.canonicalize(raw));
    }

    private ResolvedRef lookupQuantifiedRef(Map<String, ResolvedRef> refs, String raw) {
        Optional<String> core = QuantifierNormalizer.corePhrase(raw);
        if (core.isEmpty()) {
            return null;
        }
        ResolvedRef direct = lookupRef(refs, TextSupport.canonicalize(core.get()), core.get());
        if (direct != null) {
            return direct;
        }
        return lookupRefByStem(refs, core.get());
    }

    private ResolvedRef lookupObjectRef(Map<String, ResolvedRef> refs, String objectText) {
        if (objectText == null || objectText.isBlank()) {
            return null;
        }
        ResolvedRef direct = lookupRef(refs, TextSupport.canonicalize(objectText), objectText);
        if (direct != null) {
            return direct;
        }
        Optional<Ontology.OntologyTerm> term = resolver.ontology().findTerm(objectText);
        if (term.isPresent()) {
            String canonical = term.get().canonical();
            ResolvedRef byOntology = lookupRef(refs, TextSupport.canonicalize(canonical), canonical);
            if (byOntology != null) {
                return byOntology;
            }
        }
        return lookupRefByStem(refs, objectText);
    }

    private static ResolvedRef lookupRefByStem(Map<String, ResolvedRef> refs, String raw) {
        List<String> rawTokens = LexicalStems.tokens(raw);
        if (rawTokens.isEmpty()) {
            return null;
        }
        List<String> rawStems = rawTokens.stream().map(LexicalStems::stem).toList();
        if (rawStems.stream().anyMatch(stem -> stem.length() < 2)) {
            return null;
        }
        Map<String, ResolvedRef> matches = new LinkedHashMap<>();
        for (ResolvedRef ref : refs.values()) {
            List<String> refTokens = LexicalStems.tokens(ref.name());
            if (refTokens.size() != rawTokens.size()) {
                continue;
            }
            boolean same = true;
            for (int i = 0; i < rawTokens.size(); i++) {
                if (!LexicalStems.stem(refTokens.get(i)).equals(rawStems.get(i))) {
                    same = false;
                    break;
                }
            }
            if (same) {
                matches.putIfAbsent(ref.id(), ref);
            }
        }
        return matches.size() == 1 ? matches.values().iterator().next() : null;
    }

    private static String pairKey(String first, String second) {
        return first.compareTo(second) <= 0 ? first + "|" + second : second + "|" + first;
    }

    private static MemoryEntity mergeMemoryEntities(MemoryEntity a, MemoryEntity b) {
        LinkedHashSet<String> aliases = new LinkedHashSet<>(a.aliases());
        aliases.addAll(b.aliases());
        Map<String, String> attributes = new LinkedHashMap<>(a.attributes());
        attributes.putAll(b.attributes());
        LinkedHashSet<Evidence> evidence = new LinkedHashSet<>(a.evidence());
        evidence.addAll(b.evidence());
        EntityKind kind = a.kind() == EntityKind.OTHER && b.kind() != EntityKind.OTHER ? b.kind() : a.kind();
        return new MemoryEntity(a.id(), a.tenantId(), a.name(), a.canonicalName(), kind, aliases, attributes,
                Math.max(a.confidence(), b.confidence()), a.sourceId(), a.createdAt(), List.copyOf(evidence));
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
            List<EntityRelation> relations,
            List<EntityAlias> aliases,
            List<EntityMergeCandidate> mergeCandidates) {
    }

    private record FactLink(ResolvedRef from, ResolvedRef to, MemoryFact fact) {
    }

    private record ResolvedRef(String id, String name, String canonical) {
    }
}
