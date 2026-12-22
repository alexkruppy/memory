package com.enterprise.memory.store.jdbc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.store.json.StoreJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import com.fasterxml.jackson.core.type.TypeReference;

/** Реляционная реализация хранилища контента (PostgreSQL/H2-совместимый SQL). */
public class JdbcContentRepository implements ContentRepository {

    private static final String COLUMNS = """
            content_id, tenant_id, source_id, source_type, title, text, language,
            metadata, segments, created_at
            """;

    private final JdbcTemplate jdbc;

    public JdbcContentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<NormalizedContent> MAPPER = (rs, rowNum) -> {
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        return new NormalizedContent(
                rs.getString("content_id"),
                rs.getString("tenant_id"),
                rs.getString("source_id"),
                SourceType.fromString(rs.getString("source_type")),
                rs.getString("title"),
                rs.getString("text"),
                rs.getString("language"),
                createdAt,
                readStringMap(rs, "metadata"),
                readSegments(rs, "segments"));
    };

    @Override
    public void save(NormalizedContent content) {
        jdbc.update("""
                        INSERT INTO memory_content (content_id, tenant_id, source_id, source_type, title, text,
                            language, metadata, segments, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (content_id) DO UPDATE SET
                            title = EXCLUDED.title, text = EXCLUDED.text, language = EXCLUDED.language,
                            metadata = EXCLUDED.metadata, segments = EXCLUDED.segments
                        """,
                content.contentId(), content.tenantId(), content.sourceId(), content.sourceType().name(),
                content.title(), content.text(), content.language(),
                StoreJson.write(content.metadata()), StoreJson.write(content.segments()),
                OffsetDateTime.ofInstant(content.createdAt(), ZoneOffset.UTC));
    }

    @Override
    public Optional<NormalizedContent> find(String tenantId, String contentId) {
        List<NormalizedContent> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM memory_content WHERE tenant_id = ? AND content_id = ?",
                MAPPER, tenantId, contentId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<NormalizedContent> findAll(String tenantId, int limit) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM memory_content WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?",
                MAPPER, tenantId, limit);
    }

    @Override
    public List<NormalizedContent> searchText(String tenantId, String query, int limit) {
        List<String> terms = TextSupport.searchTerms(query).stream().limit(6).toList();
        if (terms.isEmpty()) {
            return findAll(tenantId, limit);
        }
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS
                + " FROM memory_content WHERE tenant_id = ? AND (");
        List<Object> params = new ArrayList<>(List.of(tenantId));
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("LOWER(REPLACE(COALESCE(text,'') || ' ' || COALESCE(title,''), 'ё', 'е')) LIKE ?");
            params.add("%" + terms.get(i) + "%");
        }
        sql.append(") ORDER BY created_at DESC LIMIT ?");
        params.add(limit);
        return jdbc.query(sql.toString(), MAPPER, params.toArray());
    }

    @Override
    public long count(String tenantId) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM memory_content WHERE tenant_id = ?", Long.class, tenantId);
        return value == null ? 0 : value;
    }

    private static Map<String, String> readStringMap(ResultSet rs, String column) throws SQLException {
        String raw = rs.getString(column);
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        Map<String, String> map = StoreJson.read(raw, new TypeReference<Map<String, String>>() {});
        return map == null ? Map.of() : map;
    }

    private static List<Segment> readSegments(ResultSet rs, String column) throws SQLException {
        String raw = rs.getString(column);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Segment> segments = StoreJson.read(raw, new TypeReference<List<Segment>>() {});
        return segments == null ? List.of() : segments;
    }
}