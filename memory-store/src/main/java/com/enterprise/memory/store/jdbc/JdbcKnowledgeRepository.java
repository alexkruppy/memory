package com.enterprise.memory.store.jdbc;

import com.enterprise.memory.domain.model.EntityAlias;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.store.json.StoreJson;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.core.type.TypeReference;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
    private final TransactionTemplate transactions;

    public JdbcKnowledgeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    private static final RowMapper<EntityAlias> ALIAS_MAPPER = (rs, rowNum) -> new EntityAlias(
            rs.getString("alias_id"), rs.getString("tenant_id"), rs.getString("entity_id"),
            rs.getString("alias"), rs.getString("normalized_alias"), rs.getString("source_id"),
            rs.getDouble("confidence"), rs.getObject("created_at", OffsetDateTime.class).toInstant());

    private static final RowMapper<EntityMergeCandidate> CANDIDATE_MAPPER = (rs, rowNum) -> {
        OffsetDateTime resolvedAt = rs.getObject("resolved_at", OffsetDateTime.class);
        return new EntityMergeCandidate(
                rs.getString("candidate_id"), rs.getString("tenant_id"), rs.getString("source_entity_id"),
                rs.getString("source_name"), rs.getString("source_kind"), rs.getString("target_entity_id"),
                rs.getString("target_name"), rs.getString("target_kind"), rs.getDouble("score"),
                rs.getString("reason"), rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                resolvedAt == null ? null : resolvedAt.toInstant());
    };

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
    public List<MemoryFact> findFactsByEntity(String tenantId, String entityId) {
        return jdbc.query("SELECT " + FACT_COLUMNS
                        + " FROM memory_fact WHERE tenant_id = ? AND (subject_id = ? OR object_entity_id = ?)",
                FACT_MAPPER, tenantId, entityId, entityId);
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

    @Override
    public List<EntityAlias> findEntityAliases(String tenantId, String normalizedAlias) {
        return jdbc.query("""
                        SELECT alias_id, tenant_id, entity_id, alias, normalized_alias, source_id, confidence, created_at
                        FROM memory_entity_alias
                        WHERE tenant_id = ? AND normalized_alias = ?
                        ORDER BY created_at DESC
                        """,
                ALIAS_MAPPER, tenantId, normalizedAlias);
    }

    @Override
    public void saveEntityAliases(String tenantId, List<EntityAlias> aliases) {
        if (aliases == null || aliases.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                        INSERT INTO memory_entity_alias (alias_id, tenant_id, entity_id, alias, normalized_alias,
                            source_id, confidence, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (alias_id) DO NOTHING
                        """,
                aliases,
                aliases.size(),
                (ps, alias) -> {
                    ps.setString(1, alias.id());
                    ps.setString(2, tenantId);
                    ps.setString(3, alias.entityId());
                    ps.setString(4, alias.alias());
                    ps.setString(5, alias.normalizedAlias());
                    ps.setString(6, alias.sourceId());
                    ps.setDouble(7, alias.confidence());
                    ps.setObject(8, asOffset(alias.createdAt()));
                });
    }

    @Override
    public Optional<EntityMergeCandidate> findMergeCandidate(String tenantId, String candidateId) {
        List<EntityMergeCandidate> rows = jdbc.query("""
                        SELECT candidate_id, tenant_id, source_entity_id, source_name, source_kind,
                            target_entity_id, target_name, target_kind, score, reason, status, created_at, resolved_at
                        FROM memory_entity_merge_candidate
                        WHERE tenant_id = ? AND candidate_id = ?
                        """,
                CANDIDATE_MAPPER, tenantId, candidateId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<EntityMergeCandidate> findMergeCandidates(String tenantId, String status, int limit) {
        if (status == null || status.isBlank()) {
            return jdbc.query("""
                            SELECT candidate_id, tenant_id, source_entity_id, source_name, source_kind,
                                target_entity_id, target_name, target_kind, score, reason, status, created_at, resolved_at
                            FROM memory_entity_merge_candidate
                            WHERE tenant_id = ?
                            ORDER BY created_at DESC LIMIT ?
                            """,
                    CANDIDATE_MAPPER, tenantId, limit);
        }
        return jdbc.query("""
                        SELECT candidate_id, tenant_id, source_entity_id, source_name, source_kind,
                            target_entity_id, target_name, target_kind, score, reason, status, created_at, resolved_at
                        FROM memory_entity_merge_candidate
                        WHERE tenant_id = ? AND status = ?
                        ORDER BY created_at DESC LIMIT ?
                        """,
                CANDIDATE_MAPPER, tenantId, status.strip().toUpperCase(Locale.ROOT), limit);
    }

    @Override
    public void saveMergeCandidates(String tenantId, List<EntityMergeCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        jdbc.batchUpdate("""
                        INSERT INTO memory_entity_merge_candidate (candidate_id, tenant_id, source_entity_id,
                            source_name, source_kind, target_entity_id, target_name, target_kind, score, reason,
                            status, created_at, resolved_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (candidate_id) DO NOTHING
                        """,
                candidates,
                candidates.size(),
                (ps, candidate) -> {
                    ps.setString(1, candidate.id());
                    ps.setString(2, tenantId);
                    ps.setString(3, candidate.sourceEntityId());
                    ps.setString(4, candidate.sourceName());
                    ps.setString(5, candidate.sourceKind());
                    ps.setString(6, candidate.targetEntityId());
                    ps.setString(7, candidate.targetName());
                    ps.setString(8, candidate.targetKind());
                    ps.setDouble(9, candidate.score());
                    ps.setString(10, candidate.reason());
                    ps.setString(11, candidate.status());
                    ps.setObject(12, asOffset(candidate.createdAt()));
                    ps.setObject(13, asOffset(candidate.resolvedAt()), Types.TIMESTAMP_WITH_TIMEZONE);
                });
    }

    @Override
    public void updateMergeCandidateStatus(String tenantId, String candidateId, String status, Instant resolvedAt) {
        jdbc.update("""
                        UPDATE memory_entity_merge_candidate
                        SET status = ?, resolved_at = ?
                        WHERE tenant_id = ? AND candidate_id = ?
                        """,
                status, asOffset(resolvedAt), tenantId, candidateId);
    }

    @Override
    public Optional<MemoryEntity> mergeEntities(String tenantId, String sourceEntityId, String targetEntityId) {
        Optional<MemoryEntity> result = transactions.execute(status -> {
            MemoryEntity source = findEntity(tenantId, sourceEntityId).orElse(null);
            MemoryEntity target = findEntity(tenantId, targetEntityId).orElse(null);
            if (source == null || target == null) {
                return Optional.<MemoryEntity>empty();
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
            LinkedHashSet<Evidence> evidence = new LinkedHashSet<>(target.evidence());
            evidence.addAll(source.evidence());
            MemoryEntity merged = new MemoryEntity(target.id(), target.tenantId(), target.name(),
                    target.canonicalName(), kind, aliases, attributes,
                    Math.max(target.confidence(), source.confidence()),
                    target.sourceId() != null ? target.sourceId() : source.sourceId(), target.createdAt(),
                    List.copyOf(evidence));

            saveEntities(tenantId, List.of(merged));
            moveAliases(tenantId, source, target, merged);
            remapFacts(tenantId, source, target);
            remapRelations(tenantId, source, target);
            jdbc.update("DELETE FROM memory_entity WHERE tenant_id = ? AND entity_id = ?", tenantId, sourceEntityId);
            return Optional.of(merged);
        });
        return result == null ? Optional.empty() : result;
    }

    private void moveAliases(String tenantId, MemoryEntity source, MemoryEntity target, MemoryEntity merged) {
        jdbc.update("UPDATE memory_entity_alias SET entity_id = ? WHERE tenant_id = ? AND entity_id = ?",
                target.id(), tenantId, source.id());
        Instant now = Instant.now();
        for (String aliasValue : merged.aliases()) {
            String normalized = normalizeAlias(aliasValue);
            if (normalized.isBlank() || normalized.equals(normalizeAlias(merged.name()))) {
                continue;
            }
            Integer count = jdbc.queryForObject("""
                            SELECT COUNT(*) FROM memory_entity_alias
                            WHERE tenant_id = ? AND entity_id = ? AND normalized_alias = ?
                            """,
                    Integer.class, tenantId, target.id(), normalized);
            if (count != null && count > 0) {
                continue;
            }
            String aliasId = Ids.deterministic(tenantId, "entity-alias", target.id(), normalized);
            jdbc.update("""
                            INSERT INTO memory_entity_alias (alias_id, tenant_id, entity_id, alias, normalized_alias,
                                source_id, confidence, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                            ON CONFLICT (alias_id) DO NOTHING
                            """,
                    aliasId, tenantId, target.id(), aliasValue, normalized, source.sourceId(),
                    source.confidence(), asOffset(now));
        }
    }

    private void remapFacts(String tenantId, MemoryEntity source, MemoryEntity target) {
        List<MemoryFact> touched = jdbc.query("SELECT " + FACT_COLUMNS
                        + " FROM memory_fact WHERE tenant_id = ? AND (subject_id IN (?, ?) OR object_entity_id IN (?, ?))",
                FACT_MAPPER, tenantId, source.id(), target.id(), source.id(), target.id());
        jdbc.update("""
                        DELETE FROM memory_fact
                        WHERE tenant_id = ? AND (subject_id IN (?, ?) OR object_entity_id IN (?, ?))
                        """,
                tenantId, source.id(), target.id(), source.id(), target.id());
        Map<String, MemoryFact> deduped = new LinkedHashMap<>();
        List<MemoryFact> ordered = touched.stream()
                .sorted((a, b) -> Boolean.compare(source.id().equals(a.subjectId()), source.id().equals(b.subjectId())))
                .toList();
        for (MemoryFact fact : ordered) {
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
        saveFacts(tenantId, new ArrayList<>(deduped.values()));
    }

    private void remapRelations(String tenantId, MemoryEntity source, MemoryEntity target) {
        List<EntityRelation> touched = jdbc.query("SELECT " + RELATION_COLUMNS
                        + " FROM memory_relation WHERE tenant_id = ? AND (from_entity_id IN (?, ?) OR to_entity_id IN (?, ?))",
                RELATION_MAPPER, tenantId, source.id(), target.id(), source.id(), target.id());
        jdbc.update("""
                        DELETE FROM memory_relation
                        WHERE tenant_id = ? AND (from_entity_id IN (?, ?) OR to_entity_id IN (?, ?))
                        """,
                tenantId, source.id(), target.id(), source.id(), target.id());
        Map<String, EntityRelation> deduped = new LinkedHashMap<>();
        List<EntityRelation> ordered = touched.stream()
                .sorted((a, b) -> Boolean.compare(source.id().equals(a.fromEntityId()) || source.id().equals(a.toEntityId()),
                        source.id().equals(b.fromEntityId()) || source.id().equals(b.toEntityId())))
                .toList();
        for (EntityRelation relation : ordered) {
            boolean fromMapped = source.id().equals(relation.fromEntityId());
            boolean toMapped = source.id().equals(relation.toEntityId());
            String fromId = fromMapped ? target.id() : relation.fromEntityId();
            String fromName = fromMapped ? target.name() : relation.fromEntityName();
            String toId = toMapped ? target.id() : relation.toEntityId();
            String toName = toMapped ? target.name() : relation.toEntityName();
            if (fromId.equals(toId) && relation.kind() == RelationKind.RELATED_TO) {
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
        saveRelations(tenantId, new ArrayList<>(deduped.values()));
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

    private static String nvl(String value) {
        return value == null ? "" : value;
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