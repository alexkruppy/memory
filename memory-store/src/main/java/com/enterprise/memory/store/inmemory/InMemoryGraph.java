package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.port.GraphPort;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory граф знаний: списки смежности, поиск соседей на глубине, связи сущности.
 * Полностью офлайн; в продакшене заменяется адаптером Neo4j.
 */
public class InMemoryGraph implements GraphPort {

    private final Map<String, Map<String, MemoryEntity>> entities = new ConcurrentHashMap<>();
    private final Map<String, List<EntityRelation>> relations = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Set<String>>> adjacency = new ConcurrentHashMap<>();

    @Override
    public void upsertEntity(String tenantId, MemoryEntity entity) {
        entities.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>()).put(entity.id(), entity);
        adjacency.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>()).computeIfAbsent(entity.id(), k -> new HashSet<>());
    }

    @Override
    public void upsertRelation(String tenantId, EntityRelation relation) {
        if (relation.fromEntityId().equals(relation.toEntityId())) {
            return;
        }
        List<EntityRelation> bucket = relations.computeIfAbsent(tenantId, k -> new ArrayList<>());
        bucket.removeIf(r -> relation.fromEntityId().equals(r.fromEntityId())
                && relation.toEntityId().equals(r.toEntityId())
                && relation.kind() == r.kind());
        bucket.add(relation);
        adjacency.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(relation.fromEntityId(), k -> new HashSet<>())
                .add(relation.toEntityId());
        adjacency.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(relation.toEntityId(), k -> new HashSet<>())
                .add(relation.fromEntityId());
    }

    @Override
    public void deleteEntity(String tenantId, String entityId) {
        Map<String, MemoryEntity> bucket = entities.get(tenantId);
        if (bucket != null) {
            bucket.remove(entityId);
        }
        List<EntityRelation> bucketRelations = relations.get(tenantId);
        if (bucketRelations != null) {
            bucketRelations.removeIf(r -> entityId.equals(r.fromEntityId()) || entityId.equals(r.toEntityId()));
        }
        Map<String, Set<String>> adj = adjacency.get(tenantId);
        if (adj != null) {
            Set<String> neighbors = adj.remove(entityId);
            if (neighbors != null) {
                for (String neighbor : neighbors) {
                    Set<String> reverse = adj.get(neighbor);
                    if (reverse != null) {
                        reverse.remove(entityId);
                    }
                }
            }
        }
    }

    @Override
    public List<String> neighbors(String tenantId, String entityId, int depth) {
        Map<String, Set<String>> adj = adjacency.get(tenantId);
        if (adj == null || !adj.containsKey(entityId)) {
            return List.of();
        }
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(entityId);
        visited.add(entityId);
        int level = 0;
        while (!queue.isEmpty() && level < Math.max(1, depth)) {
            int size = queue.size();
            for (int i = 0; i < size; i++) {
                String current = queue.poll();
                for (String next : adj.getOrDefault(current, Set.of())) {
                    if (visited.add(next)) {
                        queue.add(next);
                    }
                }
            }
            level++;
        }
        visited.remove(entityId);
        return new ArrayList<>(visited);
    }

    @Override
    public List<EntityRelation> relations(String tenantId, String entityId) {
        List<EntityRelation> bucket = relations.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        return bucket.stream()
                .filter(r -> entityId.equals(r.fromEntityId()) || entityId.equals(r.toEntityId()))
                .toList();
    }

    @Override
    public void deleteAll(String tenantId) {
        entities.remove(tenantId);
        relations.remove(tenantId);
        adjacency.remove(tenantId);
    }

    @Override
    public long countRelations(String tenantId) {
        List<EntityRelation> bucket = relations.get(tenantId);
        return bucket == null ? 0 : bucket.size();
    }
}