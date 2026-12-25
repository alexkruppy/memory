package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Детерминированный in-memory векторный индекс (косинусная близость).
 * Полностью офлайн, используется в локальном режиме; в PostgreSQL-режиме
 * ту же роль выполняет адаптер pgvector.
 */
public class InMemoryVectorIndex implements VectorIndexPort {

    private record Item(float[] vector, RetrievalItemType type, String text, Map<String, String> metadata) {
        Item {
            text = text == null ? "" : text;
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }

    private final Map<String, Map<String, Item>> byTenant = new ConcurrentHashMap<>();

    @Override
    public void upsert(String tenantId, String itemId, RetrievalItemType type, String text, float[] vector,
                       Map<String, String> metadata) {
        if (vector == null) {
            return;
        }
        byTenant.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>())
                .put(itemId, new Item(vector.clone(), type, text, metadata));
    }

    @Override
    public List<VectorHit> search(String tenantId, float[] queryVector, int topK, Set<RetrievalItemType> types) {
        Map<String, Item> bucket = byTenant.get(tenantId);
        if (bucket == null || queryVector == null) {
            return List.of();
        }
        boolean filter = types != null && !types.isEmpty();
        List<VectorHit> hits = new ArrayList<>();
        for (Map.Entry<String, Item> entry : bucket.entrySet()) {
            Item item = entry.getValue();
            if (filter && !types.contains(item.type())) {
                continue;
            }
            double score = cosine(queryVector, item.vector());
            if (Double.isNaN(score)) {
                continue;
            }
            hits.add(new VectorHit(entry.getKey(), item.type(), score, item.text(), item.metadata()));
        }
        hits.sort(Comparator.comparingDouble(VectorHit::score).reversed());
        int size = Math.min(topK <= 0 ? 10 : topK, hits.size());
        return List.copyOf(hits.subList(0, size));
    }

    @Override
    public void deleteByContent(String tenantId, String contentId) {
        Map<String, Item> bucket = byTenant.get(tenantId);
        if (bucket == null) {
            return;
        }
        bucket.entrySet().removeIf(e -> contentId.equals(e.getValue().metadata().get("contentId")));
    }

    @Override
    public void delete(String tenantId, String itemId) {
        Map<String, Item> bucket = byTenant.get(tenantId);
        if (bucket != null) {
            bucket.remove(itemId);
        }
    }

    @Override
    public void deleteAll(String tenantId) {
        byTenant.remove(tenantId);
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double normA = 0;
        double normB = 0;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        double denominator = Math.sqrt(normA) * Math.sqrt(normB);
        return denominator == 0 ? 0 : dot / denominator;
    }
}