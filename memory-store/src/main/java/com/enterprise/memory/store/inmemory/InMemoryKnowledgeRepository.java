package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.EntityAlias;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.domain.support.TextSupport;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory хранилище знаний. Сущности дедуплицируются по каноническому имени
 * (слияние алиасов и атрибутов), факты и связи хранятся с теми же индексами,
 * что и в реляционной реализации.
 */
public class InMemoryKnowledgeRepository implements KnowledgeRepository {

    private final Map<String, Map<String, MemoryEntity>> entitiesById = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> entityByCanonical = new ConcurrentHashMap<>();
    private final Map<String, Map<String, MemoryFact>> factsById = new ConcurrentHashMap<>();
    private final Map<String, Map<String, EntityRelation>> relationsById = new ConcurrentHashMap<>();
    private final Map<String, Map<String, EntityAlias>> aliasesById = new ConcurrentHashMap<>();
    private final Map<String, Map<String, EntityMergeCandidate>> candidatesById = new ConcurrentHashMap<>();

    @Override
    public void saveEntities(String tenantId, List<MemoryEntity> entities) {
        if (entities == null) {
            return;
        }
        Map<String, MemoryEntity> bucket = entitiesById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        Map<String, String> canonical = entityByCanonical.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        for (MemoryEntity entity : entities) {
            String existingId = canonical.get(TextSupport.canonicalize(entity.name()));
            if (existingId != null) {
                MemoryEntity existing = bucket.get(existingId);
                bucket.put(existingId, merge(existing, entity));
            } else {
                canonical.put(TextSupport.canonicalize(entity.name()), entity.id());
                bucket.put(entity.id(), entity);
            }
        }
    }

    @Override
    public void saveFacts(String tenantId, List<MemoryFact> facts) {
        if (facts == null) {
            return;
        }
        Map<String, MemoryFact> bucket = factsById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        for (MemoryFact fact : facts) {
            bucket.put(fact.id(), fact);
        }
    }

    @Override
    public void saveRelations(String tenantId, List<EntityRelation> relations) {
        if (relations == null) {
            return;
        }
        Map<String, EntityRelation> bucket = relationsById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        for (EntityRelation relation : relations) {
            bucket.put(relation.id(), relation);
        }
    }

    @Override
    public List<MemoryEntity> findEntities(String tenantId, int limit) {
        Map<String, MemoryEntity> bucket = entitiesById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<MemoryEntity> list = new ArrayList<>(bucket.values());
        list.sort(Comparator.comparing(MemoryEntity::createdAt).reversed());
        return capped(list, limit);
    }

    @Override
    public Optional<MemoryEntity> findEntity(String tenantId, String entityId) {
        Map<String, MemoryEntity> bucket = entitiesById.get(tenantId);
        return bucket == null ? Optional.empty() : Optional.ofNullable(bucket.get(entityId));
    }

    @Override
    public Optional<MemoryEntity> findEntityByCanonicalName(String tenantId, String canonicalName) {
        Map<String, String> canonical = entityByCanonical.get(tenantId);
        if (canonical == null) {
            return Optional.empty();
        }
        String id = canonical.get(TextSupport.canonicalize(canonicalName));
        return id == null ? Optional.empty() : findEntity(tenantId, id);
    }

    @Override
    public List<MemoryFact> findFactsBySubject(String tenantId, String entityId) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        return bucket.values().stream()
                .filter(f -> entityId.equals(f.subjectId()))
                .sorted(Comparator.comparing(MemoryFact::createdAt).reversed())
                .toList();
    }

    @Override
    public List<MemoryFact> findFactsByEntity(String tenantId, String entityId) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        if (bucket == null || entityId == null) {
            return List.of();
        }
        return bucket.values().stream()
                .filter(f -> entityId.equals(f.subjectId()) || entityId.equals(f.objectEntityId()))
                .toList();
    }

    @Override
    public Optional<MemoryFact> findFact(String tenantId, String factId) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        return bucket == null ? Optional.empty() : Optional.ofNullable(bucket.get(factId));
    }

    @Override
    public List<MemoryFact> findFactsBySource(String tenantId, String sourceId) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        return bucket.values().stream()
                .filter(f -> sourceId.equals(f.sourceId()))
                .sorted(Comparator.comparing(MemoryFact::createdAt).reversed())
                .toList();
    }

    @Override
    public List<MemoryFact> findAllFacts(String tenantId, int limit) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<MemoryFact> list = new ArrayList<>(bucket.values());
        list.sort(Comparator.comparing(MemoryFact::createdAt).reversed());
        return capped(list, limit);
    }

    @Override
    public List<MemoryFact> searchFacts(String tenantId, String query, int limit) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        if (bucket == null || query == null || query.isBlank()) {
            return List.of();
        }
        List<String> terms = TextSupport.searchTerms(query).stream().limit(8).toList();
        if (terms.isEmpty()) {
            return List.of();
        }
        List<ScoredFact> scored = new ArrayList<>();
        for (MemoryFact fact : bucket.values()) {
            String haystack = TextSupport.foldYo(fact.subjectName() + " " + fact.predicate() + " "
                    + fact.objectText() + " " + nvl(fact.value())).toLowerCase(Locale.ROOT);
            int hits = 0;
            for (String term : terms) {
                if (haystack.contains(term)) {
                    hits++;
                }
            }
            if (hits > 0) {
                scored.add(new ScoredFact(fact, hits));
            }
        }
        scored.sort(Comparator
                .comparingInt(ScoredFact::hits).reversed()
                .thenComparing(Comparator.comparing(ScoredFact::fact,
                        Comparator.comparing(MemoryFact::createdAt).reversed())));
        int size = Math.min(limit <= 0 ? 20 : limit, scored.size());
        return scored.stream().limit(size).map(ScoredFact::fact).toList();
    }

    @Override
    public List<EntityRelation> findAllRelations(String tenantId, int limit) {
        Map<String, EntityRelation> bucket = relationsById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<EntityRelation> list = new ArrayList<>(bucket.values());
        list.sort(Comparator.comparing(EntityRelation::createdAt).reversed());
        return capped(list, limit);
    }

    @Override
    public List<EntityRelation> findRelationsByEntity(String tenantId, String entityId) {
        Map<String, EntityRelation> bucket = relationsById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        return bucket.values().stream()
                .filter(r -> entityId.equals(r.fromEntityId()) || entityId.equals(r.toEntityId()))
                .sorted(Comparator.comparing(EntityRelation::createdAt).reversed())
                .toList();
    }

    @Override
    public long countEntities(String tenantId) {
        Map<String, MemoryEntity> bucket = entitiesById.get(tenantId);
        return bucket == null ? 0 : bucket.size();
    }

    @Override
    public long countFacts(String tenantId) {
        Map<String, MemoryFact> bucket = factsById.get(tenantId);
        return bucket == null ? 0 : bucket.size();
    }

    @Override
    public List<EntityAlias> findEntityAliases(String tenantId, String normalizedAlias) {
        Map<String, EntityAlias> bucket = aliasesById.get(tenantId);
        if (bucket == null || normalizedAlias == null) {
            return List.of();
        }
        return bucket.values().stream()
                .filter(alias -> normalizedAlias.equals(alias.normalizedAlias()))
                .toList();
    }

    @Override
    public void saveEntityAliases(String tenantId, List<EntityAlias> aliases) {
        if (aliases == null || aliases.isEmpty()) {
            return;
        }
        Map<String, EntityAlias> bucket = aliasesById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        for (EntityAlias alias : aliases) {
            bucket.putIfAbsent(alias.id(), alias);
        }
    }

    @Override
    public Optional<EntityMergeCandidate> findMergeCandidate(String tenantId, String candidateId) {
        Map<String, EntityMergeCandidate> bucket = candidatesById.get(tenantId);
        return bucket == null ? Optional.empty() : Optional.ofNullable(bucket.get(candidateId));
    }

    @Override
    public List<EntityMergeCandidate> findMergeCandidates(String tenantId, String status, int limit) {
        Map<String, EntityMergeCandidate> bucket = candidatesById.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<EntityMergeCandidate> list = bucket.values().stream()
                .filter(candidate -> status == null || status.isBlank() || status.equalsIgnoreCase(candidate.status()))
                .sorted(Comparator.comparing(EntityMergeCandidate::createdAt).reversed())
                .toList();
        return capped(list, limit);
    }

    @Override
    public void saveMergeCandidates(String tenantId, List<EntityMergeCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        Map<String, EntityMergeCandidate> bucket = candidatesById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        for (EntityMergeCandidate candidate : candidates) {
            bucket.putIfAbsent(candidate.id(), candidate);
        }
    }

    @Override
    public void updateMergeCandidateStatus(String tenantId, String candidateId, String status, Instant resolvedAt) {
        Map<String, EntityMergeCandidate> bucket = candidatesById.get(tenantId);
        if (bucket == null) {
            return;
        }
        bucket.computeIfPresent(candidateId, (id, candidate) -> new EntityMergeCandidate(
                candidate.id(), candidate.tenantId(), candidate.sourceEntityId(), candidate.sourceName(),
                candidate.sourceKind(), candidate.targetEntityId(), candidate.targetName(), candidate.targetKind(),
                candidate.score(), candidate.reason(), status, candidate.createdAt(), resolvedAt));
    }

    @Override
    public synchronized Optional<MemoryEntity> mergeEntities(String tenantId, String sourceEntityId,
                                                               String targetEntityId) {
        MemoryEntity source = findEntity(tenantId, sourceEntityId).orElse(null);
        MemoryEntity target = findEntity(tenantId, targetEntityId).orElse(null);
        if (source == null || target == null) {
            return Optional.empty();
        }
        Set<String> aliases = new LinkedHashSet<>(target.aliases());
        if (!source.name().equals(target.name())) {
            aliases.add(source.name());
        }
        aliases.addAll(source.aliases());
        aliases.remove(target.name());
        Map<String, String> attributes = new LinkedHashMap<>(target.attributes());
        attributes.putAll(source.attributes());
        EntityKind kind = target.kind() == EntityKind.OTHER && source.kind() != EntityKind.OTHER
                ? source.kind() : target.kind();
        MemoryEntity merged = new MemoryEntity(target.id(), target.tenantId(), target.name(), target.canonicalName(),
                kind, aliases, attributes, Math.max(target.confidence(), source.confidence()),
                target.sourceId() != null ? target.sourceId() : source.sourceId(), target.createdAt(),
                mergedEvidence(target, source));

        Map<String, MemoryEntity> entityBucket = entitiesById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        entityBucket.remove(sourceEntityId);
        entityBucket.put(targetEntityId, merged);
        Map<String, String> canonicalBucket = entityByCanonical.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        canonicalBucket.entrySet().removeIf(e -> sourceEntityId.equals(e.getValue()));
        canonicalBucket.put(TextSupport.canonicalize(merged.name()), targetEntityId);
        canonicalBucket.put(TextSupport.canonicalize(source.name()), targetEntityId);
        if (source.canonicalName() != null) {
            canonicalBucket.put(TextSupport.canonicalize(source.canonicalName()), targetEntityId);
        }

        // Алиасы исходной сущности переносим на целевую и добавляем старое имя.
        Map<String, EntityAlias> aliasBucket = aliasesById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        Instant now = Instant.now();
        for (Map.Entry<String, EntityAlias> entry : new ArrayList<>(aliasBucket.entrySet())) {
            EntityAlias alias = entry.getValue();
            if (sourceEntityId.equals(alias.entityId())) {
                aliasBucket.put(entry.getKey(), new EntityAlias(alias.id(), alias.tenantId(), targetEntityId,
                        alias.alias(), alias.normalizedAlias(), alias.sourceId(), alias.confidence(), alias.createdAt()));
            }
        }
        for (String aliasValue : aliases) {
            String normalized = normalizeAlias(aliasValue);
            if (normalized.isBlank() || normalized.equals(normalizeAlias(merged.name()))) {
                continue;
            }
            String aliasId = Ids.deterministic(tenantId, "entity-alias", targetEntityId, normalized);
            aliasBucket.putIfAbsent(aliasId, new EntityAlias(aliasId, tenantId, targetEntityId, aliasValue,
                    normalized, source.sourceId(), source.confidence(), now));
        }

        remapFacts(tenantId, source, target);
        remapRelations(tenantId, source, target);
        return Optional.of(merged);
    }

    private void remapFacts(String tenantId, MemoryEntity source, MemoryEntity target) {
        Map<String, MemoryFact> bucket = factsById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        List<MemoryFact> touched = bucket.values().stream()
                .filter(f -> source.id().equals(f.subjectId()) || source.id().equals(f.objectEntityId())
                        || target.id().equals(f.subjectId()) || target.id().equals(f.objectEntityId()))
                .toList();
        touched.forEach(f -> bucket.remove(f.id()));
        Map<String, MemoryFact> deduped = new LinkedHashMap<>();
        for (MemoryFact fact : touched) {
            boolean subjectMapped = source.id().equals(fact.subjectId());
            boolean objectMapped = source.id().equals(fact.objectEntityId());
            String subjectId = subjectMapped ? target.id() : fact.subjectId();
            String subjectName = subjectMapped ? target.name() : fact.subjectName();
            String objectEntityId = objectMapped ? target.id() : fact.objectEntityId();
            String discriminator = fact.objectText() == null || fact.objectText().isBlank()
                    ? nvl(fact.value()) : fact.objectText();
            String id = subjectMapped
                    ? Ids.deterministic(tenantId, "fact", TextSupport.canonicalize(subjectName),
                    TextSupport.canonicalize(fact.predicate()), TextSupport.canonicalize(discriminator))
                    : fact.id();
            MemoryFact remapped = new MemoryFact(id, fact.tenantId(), subjectId, subjectName, fact.predicate(),
                    fact.kind(), fact.objectText(), objectEntityId, fact.value(), fact.validFrom(), fact.validTo(),
                    fact.confidence(), fact.sourceId(), fact.createdAt(), fact.evidence());
            String key = subjectId + "|" + TextSupport.canonicalize(fact.predicate()) + "|"
                    + TextSupport.canonicalize(nvl(fact.objectText())) + "|" + TextSupport.canonicalize(nvl(fact.value()));
            MemoryFact existing = deduped.get(key);
            deduped.put(key, existing == null ? remapped : mergeFact(existing, remapped));
        }
        bucket.putAll(deduped);
    }

    private void remapRelations(String tenantId, MemoryEntity source, MemoryEntity target) {
        Map<String, EntityRelation> bucket = relationsById.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());
        List<EntityRelation> touched = bucket.values().stream()
                .filter(r -> source.id().equals(r.fromEntityId()) || source.id().equals(r.toEntityId())
                        || target.id().equals(r.fromEntityId()) || target.id().equals(r.toEntityId()))
                .toList();
        touched.forEach(r -> bucket.remove(r.id()));
        Map<String, EntityRelation> deduped = new LinkedHashMap<>();
        for (EntityRelation relation : touched) {
            boolean fromMapped = source.id().equals(relation.fromEntityId());
            boolean toMapped = source.id().equals(relation.toEntityId());
            String fromId = fromMapped ? target.id() : relation.fromEntityId();
            String fromName = fromMapped ? target.name() : relation.fromEntityName();
            String toId = toMapped ? target.id() : relation.toEntityId();
            String toName = toMapped ? target.name() : relation.toEntityName();
            if (fromId.equals(toId) && relation.kind() == com.enterprise.memory.domain.model.RelationKind.RELATED_TO) {
                // Self-ссылки после объединения дубля не сохраняем как отдельное ребро.
                continue;
            }
            String id = fromMapped || toMapped
                    ? Ids.deterministic(tenantId, "relation", TextSupport.canonicalize(fromName),
                    relation.kind().name().toLowerCase(Locale.ROOT), TextSupport.canonicalize(toName))
                    : relation.id();
            EntityRelation remapped = new EntityRelation(id, relation.tenantId(), fromId, fromName, toId, toName,
                    relation.kind(), relation.confidence(), relation.evidence(), relation.createdAt());
            String key = fromId + "|" + relation.kind().name() + "|" + toId;
            EntityRelation existing = deduped.get(key);
            deduped.put(key, existing == null ? remapped : mergeRelation(existing, remapped));
        }
        bucket.putAll(deduped);
    }

    private static MemoryFact mergeFact(MemoryFact a, MemoryFact b) {
        LinkedHashSet<Evidence> evidence = new LinkedHashSet<>(a.evidence());
        evidence.addAll(b.evidence());
        return new MemoryFact(a.id(), a.tenantId(), a.subjectId(), a.subjectName(), a.predicate(), a.kind(),
                a.objectText(), a.objectEntityId(), a.value(), a.validFrom(), a.validTo(),
                Math.max(a.confidence(), b.confidence()),
                a.sourceId() != null ? a.sourceId() : b.sourceId(), a.createdAt(), List.copyOf(evidence));
    }

    private static EntityRelation mergeRelation(EntityRelation a, EntityRelation b) {
        LinkedHashSet<Evidence> evidence = new LinkedHashSet<>(a.evidence());
        evidence.addAll(b.evidence());
        return new EntityRelation(a.id(), a.tenantId(), a.fromEntityId(), a.fromEntityName(), a.toEntityId(),
                a.toEntityName(), a.kind(), Math.max(a.confidence(), b.confidence()), List.copyOf(evidence),
                a.createdAt());
    }

    private static String normalizeAlias(String value) {
        return value == null ? "" : TextSupport.foldYo(TextSupport.canonicalize(value))
                .replace('ё', 'е').replaceAll("\\s+", " ").strip();
    }

    private static MemoryEntity merge(MemoryEntity existing, MemoryEntity updated) {
        Set<String> aliases = new LinkedHashSet<>(existing.aliases());
        aliases.add(updated.name());
        aliases.addAll(updated.aliases());
        Map<String, String> attributes = new LinkedHashMap<>(existing.attributes());
        attributes.putAll(updated.attributes());
        MemoryEntity stronger = updated.confidence() >= existing.confidence() ? updated : existing;
        return new MemoryEntity(existing.id(), existing.tenantId(), stronger.name(),
                existing.canonicalName(), stronger.kind(), aliases, attributes,
                Math.max(existing.confidence(), updated.confidence()), stronger.sourceId(),
                existing.createdAt(), mergedEvidence(existing, updated));
    }

    private static List<com.enterprise.memory.domain.model.Evidence> mergedEvidence(
            MemoryEntity a, MemoryEntity b) {
        List<com.enterprise.memory.domain.model.Evidence> evidence =
                new ArrayList<>(a.evidence());
        for (com.enterprise.memory.domain.model.Evidence e : b.evidence()) {
            if (evidence.stream().noneMatch(x -> x.sourceId().equals(e.sourceId())
                    && x.quote().equals(e.quote()))) {
                evidence.add(e);
            }
        }
        return List.copyOf(evidence);
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static <T> List<T> capped(List<T> list, int limit) {
        int size = Math.min(limit <= 0 ? 20 : limit, list.size());
        return List.copyOf(list.subList(0, size));
    }

    /** Факт с числом совпавших токенов запроса. */
    private record ScoredFact(MemoryFact fact, int hits) {
    }

    void clear() {
        entitiesById.clear();
        entityByCanonical.clear();
        factsById.clear();
        relationsById.clear();
        aliasesById.clear();
        candidatesById.clear();
    }
}