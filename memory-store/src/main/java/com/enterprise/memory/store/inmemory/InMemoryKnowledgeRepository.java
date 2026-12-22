package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.TextSupport;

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
    }
}