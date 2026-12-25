package com.enterprise.memory.store.jdbc;

import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.store.json.StoreJson;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Векторный индекс на базе pgvector (PostgreSQL). Колонка embedding хранит
 * вектор, совместимый с текущей размерностью эмбеддингов; поиск — по косинусной близости.
 * Таблица memory_vector создаётся миграцией V1_1__pg_vector.sql.
 */
public class PgVectorIndex implements VectorIndexPort {

    private final JdbcTemplate jdbc;

    public PgVectorIndex(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void upsert(String tenantId, String itemId, RetrievalItemType type, String text, float[] vector,
                       Map<String, String> metadata) {
        if (vector == null) {
            return;
        }
        Map<String, String> safe = metadata == null ? Map.of() : metadata;
        jdbc.update("""
                        INSERT INTO memory_vector (tenant_id, item_id, item_type, text, metadata, content_id, embedding)
                        VALUES (?, ?, ?, ?, ?, ?, CAST(? AS vector))
                        ON CONFLICT (tenant_id, item_id) DO UPDATE SET
                            item_type = EXCLUDED.item_type, text = EXCLUDED.text,
                            metadata = EXCLUDED.metadata, content_id = EXCLUDED.content_id,
                            embedding = EXCLUDED.embedding
                        """,
                tenantId, itemId, type.name(), text == null ? "" : text, StoreJson.write(safe),
                safe.get("contentId"), toVectorString(vector));
    }

    @Override
    public List<VectorHit> search(String tenantId, float[] queryVector, int topK, Set<RetrievalItemType> types) {
        if (queryVector == null) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder("""
                SELECT item_id, item_type, text, metadata, 1 - (embedding <=> CAST(? AS vector)) AS score
                FROM memory_vector
                WHERE tenant_id = ?""");
        List<Object> params = new ArrayList<>(List.of(toVectorString(queryVector), tenantId));
        Set<RetrievalItemType> filter = types == null || types.isEmpty() ? Set.of(RetrievalItemType.values()) : types;
        sql.append(" AND item_type IN (");
        List<String> placeholders = new ArrayList<>();
        for (RetrievalItemType type : filter) {
            placeholders.add("?");
            params.add(type.name());
        }
        sql.append(String.join(",", placeholders)).append(")");
        sql.append(" ORDER BY embedding <=> CAST(? AS vector) LIMIT ?");
        params.add(toVectorString(queryVector));
        params.add(topK <= 0 ? 10 : topK);

        return jdbc.query(sql.toString(),
                (rs, rowNum) -> {
                    String metadataRaw = rs.getString("metadata");
                    Map<String, String> metadata = metadataRaw == null || metadataRaw.isBlank()
                            ? Map.of()
                            : StoreJson.read(metadataRaw, new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {
                            });
                    return new VectorHit(
                            rs.getString("item_id"),
                            RetrievalItemType.fromName(rs.getString("item_type")),
                            rs.getDouble("score"),
                            rs.getString("text"),
                            metadata == null ? Map.of() : metadata);
                },
                params.toArray());
    }

    @Override
    public void deleteByContent(String tenantId, String contentId) {
        jdbc.update("DELETE FROM memory_vector WHERE tenant_id = ? AND content_id = ?", tenantId, contentId);
    }

    @Override
    public void delete(String tenantId, String itemId) {
        jdbc.update("DELETE FROM memory_vector WHERE tenant_id = ? AND item_id = ?", tenantId, itemId);
    }

    @Override
    public void deleteAll(String tenantId) {
        jdbc.update("DELETE FROM memory_vector WHERE tenant_id = ?", tenantId);
    }

    private static String toVectorString(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}