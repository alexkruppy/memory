package com.enterprise.memory.store.jdbc;

import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.store.json.StoreJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import com.fasterxml.jackson.core.type.TypeReference;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Реляционная реализация хранилища знаний: сущности, факты, связи. */
public class JdbcKnowledgeRepository implements KnowledgeRepository {

    private static final TypeReference<Set<String>> STRING_SET = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };
    private static final TypeReference<List<Evidence>> EVIDENCE_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;

    public JdbcKnowledgeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String ENTITY_COLUMNS = """
            entity_id, tenant_id, name, canonical_name, kind, aliases, attributes,
            confidence, source_id, evidence, created_at
            """;

    private static final RowMapper<MemoryEntity> ENTITY_MAPPER = (rs, rowNum) -> {
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        return new MemoryEntity(
                rs.getString("entity_id"), rs.getString("tenant_id"), rs.getString("name"),
                rs.getString("canonical_name"), EntityKind.fromString(rs.getString("kind")),
                readSet(rs, "aliases"), readMap(rs, "attributes"), rs.getDouble("confidence"),
                rs.getString("source_id"), createdAt, readEvidence(rs, "evidence"));
    };

    private static final String FACT_COLUMNS = """
            fact_id, tenant_id, subject_id, subject_name, predicate, kind, object_text,
            object_entity_id, fact_value, valid_from, valid_to, confidence, source_id,
            evidence, created_at
            """;

    private static final RowMapper<MemoryFact> FACT_MAPPER = (rs, rowNum) -> {
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        OffsetDateTime validFrom = rs.getObject("valid_from", OffsetDateTime.class);
        OffsetDateTime validTo = rs.getObject("valid_to", OffsetDateTime.class);
        return new MemoryFact(
                rs.getString("fact_id"), rs.getString("tenant_id"), rs.getString("subject_id"),
                rs.getString("subject_name"), rs.getString("predicate"),
                FactKind.fromString(rs.getString("kind")), rs.getString("object_text"),
                rs.getString("object_entity_id"), rs.getString("fact_value"),
                validFrom == null ? null : validFrom.toInstant(),
                validTo == null ? null : validTo.toInstant(),
                rs.getDouble("confidence"), rs.getString("source_id"), createdAt,
                readEvidence(rs, "evidence"));
    };

    private static final String RELATION_COLUMNS = """
            relation_id, tenant_id, from_entity_id, from_entity_name, to_entity_id,
            to_entity_name, kind, confidence, evidence, created_at
            """;

    private static final RowMapper<EntityRelation> RELATION_MAPPER = (rs, rowNum) -> {
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        return new EntityRelation(
                rs.getString("relation_id"), rs.getString("tenant_id"), rs.getString("from_entity_id"),
                rs.getString("from_entity_name"), rs.getString("to_entity_id"),
                rs.getString("to_entity_name"), RelationKind.fromString(rs.getString("kind")),
                rs.getDouble("confidence"), readEvidence(rs, "evidence"), createdAt);
    };

    @Override
    public void saveEntities(String tenantId, List<MemoryEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                        INSERT INTO memory_entity (entity_id, tenant_id, name, canonical_name, kind, aliases,
                            attributes, confidence, source_id, evidence, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (entity_id) DO UPDATE SET
                            name = EXCLUDED.name, canonical_name = EXCLUDED.canonical_name,
                            kind = EXCLUDED.kind, aliases = EXCLUDED.aliases,
                            attributes = EXCLUDED.attributes, confidence = GREATEST(memory_entity.confidence, EXCLUDED.confidence),
                            source_id = EXCLUDED.source_id, evidence = EXCLUDED.evidence
                        """,
                entities,
                entities.size(),
                (ps, entity) -> {
                    ps.setString(1, entity.id());
                    ps.setString(2, entity.tenantId());
                    ps.setString(3, entity.name());
                    ps.setString(4, entity.canonicalName());
                    ps.setString(5, entity.kind().name());
                    ps.setString(6, StoreJson.write(entity.aliases()));
                    ps.setString(7, StoreJson.write(entity.attributes()));
                    ps.setDouble(8, entity.confidence());
                    ps.setString(9, entity.sourceId());
                    ps.setString(10, StoreJson.write(entity.evidence()));
                    ps.setObject(11, OffsetDateTime.ofInstant(entity.createdAt(), ZoneOffset.UTC));
                });
    }

    @Override
    public void saveFacts(String tenantId, List<MemoryFact> facts) {
        if (facts == null || facts.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                        INSERT INTO memory_fact (fact_id, tenant_id, subject_id, subject_name, predicate, kind,
                            object_text, object_entity_id, fact_value, valid_from, valid_to, confidence,
                            source_id, evidence, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (fact_id) DO UPDATE SET
                            subject_id = EXCLUDED.subject_id, subject_name = EXCLUDED.subject_name,
                            predicate = EXCLUDED.predicate, kind = EXCLUDED.kind,
                            object_text = EXCLUDED.object_text, object_entity_id = EXCLUDED.object_entity_id,
                            fact_value = EXCLUDED.fact_value, confidence = EXCLUDED.confidence,
                            source_id = EXCLUDED.source_id, evidence = EXCLUDED.evidence
                        """,
                facts,
                facts.size(),
                (ps, fact) -> {
                    ps.setString(1, fact.id());
                    ps.setString(2, fact.tenantId());
                    ps.setString(3, fact.subjectId());
                    ps.setString(4, fact.subjectName());
                    ps.setString(5, fact.predicate());
                    ps.setString(6, fact.kind().name());
                    ps.setString(7, fact.objectText());
                    ps.setString(8, fact.objectEntityId());
                    ps.setString(9, fact.value());
                    ps.setObject(10, asOffset(fact.validFrom()), Types.TIMESTAMP_WITH_TIMEZONE);
                    ps.setObject(11, asOffset(fact.validTo()), Types.TIMESTAMP_WITH_TIMEZONE);
                    ps.setDouble(12, fact.confidence());
                    ps.setString(13, fact.sourceId());
                    ps.setString(14, StoreJson.write(fact.evidence()));
                    ps.setObject(15, OffsetDateTime.ofInstant(fact.createdAt(), ZoneOffset.UTC));
                });
    }

    @Override
    public void saveRelations(String tenantId, List<EntityRelation> relations) {
        if (relations == null || relations.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                        INSERT INTO memory_relation (relation_id, tenant_id, from_entity_id, from_entity_name,
                            to_entity_id, to_entity_name, kind, confidence, evidence, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (relation_id) DO UPDATE SET
                            from_entity_id = EXCLUDED.from_entity_id, from_entity_name = EXCLUDED.from_entity_name,
                            to_entity_id = EXCLUDED.to_entity_id, to_entity_name = EXCLUDED.to_entity_name,
                            kind = EXCLUDED.kind, confidence = EXCLUDED.confidence,
                            evidence = EXCLUDED.evidence
                        """,
                relations,
                relations.size(),
                (ps, relation) -> {
                    ps.setString(1, relation.id());
                    ps.setString(2, relation.tenantId());
                    ps.setString(3, relation.fromEntityId());
                    ps.setString(4, relation.fromEntityName());
                    ps.setString(5, relation.toEntityId());
                    ps.setString(6, relation.toEntityName());
                    ps.setString(7, relation.kind().name());
                    ps.setDouble(8, relation.confidence());
                    ps.setString(9, StoreJson.write(relation.evidence()));
                    ps.setObject(10, OffsetDateTime.ofInstant(relation.createdAt(), ZoneOffset.UTC));
                });
    }

    @Override
    public List<MemoryEntity> findEntities(String tenantId, int limit) {
        return jdbc.query("SELECT " + ENTITY_COLUMNS
                + " FROM memory_entity WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?",
                ENTITY_MAPPER, tenantId, limit);
    }

    @Override
    public Optional<MemoryEntity> findEntity(String tenantId, String entityId) {
        List<MemoryEntity> rows = jdbc.query("SELECT " + ENTITY_COLUMNS
                + " FROM memory_entity WHERE tenant_id = ? AND entity_id = ?",
                ENTITY_MAPPER, tenantId, entityId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public Optional<MemoryEntity> findEntityByCanonicalName(String tenantId, String canonicalName) {
        List<MemoryEntity> rows = jdbc.query("SELECT " + ENTITY_COLUMNS
                + " FROM memory_entity WHERE tenant_id = ? AND canonical_name = ?",
                ENTITY_MAPPER, tenantId, TextSupport.canonicalize(canonicalName));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<MemoryFact> findFactsBySubject(String tenantId, String entityId) {
        return jdbc.query("SELECT " + FACT_COLUMNS
                + " FROM memory_fact WHERE tenant_id = ? AND subject_id = ? ORDER BY created_at DESC LIMIT 200",
                FACT_MAPPER, tenantId, entityId);
    }

    @Override
    public Optional<MemoryFact> findFact(String tenantId, String factId) {
        List<MemoryFact> rows = jdbc.query("SELECT " + FACT_COLUMNS
                + " FROM memory_fact WHERE tenant_id = ? AND fact_id = ?",
                FACT_MAPPER, tenantId, factId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<MemoryFact> findFactsBySource(String tenantId, String sourceId) {
        return jdbc.query("SELECT " + FACT_COLUMNS
                + " FROM memory_fact WHERE tenant_id = ? AND source_id = ? ORDER BY created_at DESC LIMIT 200",
                FACT_MAPPER, tenantId, sourceId);
    }

    @Override
    public List<MemoryFact> findAllFacts(String tenantId, int limit) {
        return jdbc.query("SELECT " + FACT_COLUMNS
                + " FROM memory_fact WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?",
                FACT_MAPPER, tenantId, limit);
    }

    @Override
    public List<MemoryFact> searchFacts(String tenantId, String query, int limit) {
        List<String> terms = TextSupport.searchTerms(query).stream().limit(6).toList();
        if (terms.isEmpty()) {
            return findAllFacts(tenantId, limit);
        }
        StringBuilder sql = new StringBuilder("SELECT " + FACT_COLUMNS
                + " FROM memory_fact WHERE tenant_id = ? AND (");
        List<Object> params = new ArrayList<>(List.of(tenantId));
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("LOWER(REPLACE(coalesce(subject_name,'') || ' ' || coalesce(predicate,'') || ' '"
                    + " || coalesce(object_text,'') || ' ' || coalesce(fact_value,''), 'ё', 'е')) LIKE ?");
            params.add("%" + terms.get(i) + "%");
        }
        sql.append(") ORDER BY created_at DESC LIMIT ?");
        params.add(limit);
        return jdbc.query(sql.toString(), FACT_MAPPER, params.toArray());
    }

    @Override
    public List<EntityRelation> findAllRelations(String tenantId, int limit) {
        return jdbc.query("SELECT " + RELATION_COLUMNS
                + " FROM memory_relation WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?",
                RELATION_MAPPER, tenantId, limit);
    }

    @Override
    public List<EntityRelation> findRelationsByEntity(String tenantId, String entityId) {
        return jdbc.query("SELECT " + RELATION_COLUMNS
                + " FROM memory_relation WHERE tenant_id = ? AND (from_entity_id = ? OR to_entity_id = ?)"
                + " ORDER BY created_at DESC LIMIT 200",
                RELATION_MAPPER, tenantId, entityId, entityId);
    }

    @Override
    public long countEntities(String tenantId) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM memory_entity WHERE tenant_id = ?", Long.class, tenantId);
        return value == null ? 0 : value;
    }

    @Override
    public long countFacts(String tenantId) {
        Long value = jdbc.queryForObject(
                "SELECT COUNT(*) FROM memory_fact WHERE tenant_id = ?", Long.class, tenantId);
        return value == null ? 0 : value;
    }

    private static OffsetDateTime asOffset(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Set<String> readSet(ResultSet rs, String column) throws SQLException {
        String raw = rs.getString(column);
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> value = StoreJson.read(raw, STRING_SET);
        return value == null ? Set.of() : value;
    }

    private static Map<String, String> readMap(ResultSet rs, String column) throws SQLException {
        String raw = rs.getString(column);
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        Map<String, String> value = StoreJson.read(raw, STRING_MAP);
        return value == null ? Map.of() : value;
    }

    private static List<Evidence> readEvidence(ResultSet rs, String column) throws SQLException {
        String raw = rs.getString(column);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Evidence> value = StoreJson.read(raw, EVIDENCE_LIST);
        return value == null ? List.of() : value;
    }
}