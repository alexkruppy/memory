package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.retrieval.RetrievalItemType;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Векторный индекс. В продакшене реализуется адаптером pgvector,
 * в локальном режиме — детерминированным in-memory индексом.
 */
public interface VectorIndexPort {

    void upsert(String tenantId, String itemId, RetrievalItemType type, String text, float[] vector,
                Map<String, String> metadata);

    List<VectorHit> search(String tenantId, float[] queryVector, int topK, Set<RetrievalItemType> types);

    void deleteByContent(String tenantId, String contentId);

    void delete(String tenantId, String itemId);

    void deleteAll(String tenantId);

    /** Результат векторного поиска. */
    record VectorHit(String itemId, RetrievalItemType type, double score, String text, Map<String, String> metadata) {
        public VectorHit {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }
}
