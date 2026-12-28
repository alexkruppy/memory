package com.enterprise.memory.store.neo4j;

import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.support.Ids;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Values;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Граф знаний на базе Neo4j. Сущности — узлы Entity, связи — рёбра с типом по
 * {@link RelationKind}. Тип ребра формируется из whitelist-значения enum, поэтому
 * подстановка в Cypher безопасна. Тенантная изоляция — через свойство tenant узла.
 */
public class Neo4jGraph implements GraphPort {

    private static final String ALL_RELATION_TYPES =
            "PARTY_TO|WORKS_FOR|REPRESENTS|OWNS|PAYS|SUPERSEDES|RELATED_TO|MENTIONED_WITH";

    private final Driver driver;
    private final SessionConfig sessionConfig;

    public Neo4jGraph(Driver driver) {
        this(driver, SessionConfig.forDatabase("neo4j"));
    }

    Neo4jGraph(Driver driver, SessionConfig sessionConfig) {
        this.driver = driver;
        this.sessionConfig = sessionConfig;
    }

    @Override
    public void upsertEntity(String tenantId, MemoryEntity entity) {
        try (Session session = driver.session(sessionConfig)) {
            session.run("""
                            MERGE (e:Entity {id: $id, tenant: $tenant})
                            ON CREATE SET e.name = $name, e.canonical = $canonical, e.kind = $kind,
                                          e.createdAt = $createdAt
                            ON MATCH SET e.name = $name, e.kind = $kind
                            """,
                    Values.parameters("id", entity.id(), "tenant", entity.tenantId(), "name", entity.name(),
                            "canonical", entity.canonicalName(), "kind", entity.kind().name(),
                            "createdAt", entity.createdAt().toString()));
        }
    }

    @Override
    public void upsertRelation(String tenantId, EntityRelation relation) {
        if (relation.fromEntityId().equals(relation.toEntityId())) {
            return;
        }
        relation.kind().name(); // гарантирует не-null kind
        String relType = validateRelType(relation.kind().name());
        try (Session session = driver.session(sessionConfig)) {
            session.run("""
                            MERGE (a:Entity {id: $fromId, tenant: $tenant})
                            MERGE (b:Entity {id: $toId, tenant: $tenant})
                            MERGE (a)-[r:%s]->(b)
                            SET r.confidence = $confidence, r.updatedAt = $updatedAt
                            """.formatted(relType),
                    Values.parameters("fromId", relation.fromEntityId(), "toId", relation.toEntityId(),
                            "tenant", tenantId, "confidence", relation.confidence(),
                            "updatedAt", relation.createdAt().toString()));
        }
    }

    @Override
    public void deleteEntity(String tenantId, String entityId) {
        try (Session session = driver.session(sessionConfig)) {
            session.run("MATCH (e:Entity {id: $id, tenant: $tenant}) DETACH DELETE e",
                    Values.parameters("id", entityId, "tenant", tenantId));
        }
    }

    @Override
    public List<String> neighbors(String tenantId, String entityId, int depth) {
        int safeDepth = Math.max(1, Math.min(3, depth));
        String query = "MATCH (e:Entity {id: $id, tenant: $tenant})-[*1.." + safeDepth + "]-"
                + "(n:Entity) RETURN DISTINCT n.id AS neighbor";
        try (Session session = driver.session(sessionConfig)) {
            Result result = session.run(query,
                    Values.parameters("id", entityId, "tenant", tenantId));
            List<String> neighbors = new ArrayList<>();
            while (result.hasNext()) {
                neighbors.add(result.next().get("neighbor").asString());
            }
            return neighbors;
        }
    }

    @Override
    public List<EntityRelation> relations(String tenantId, String entityId) {
        String query = """
                MATCH (a:Entity {id: $id, tenant: $tenant})-[r]->(b:Entity)
                RETURN a.id AS fromId, a.name AS fromName, b.id AS toId, b.name AS toName,
                       type(r) AS relType, coalesce(r.confidence, 0.5) AS confidence
                """;
        try (Session session = driver.session(sessionConfig)) {
            Result result = session.run(query, Values.parameters("id", entityId, "tenant", tenantId));
            List<EntityRelation> relations = new ArrayList<>();
            Instant now = Instant.now();
            while (result.hasNext()) {
                var record = result.next();
                String relType = record.get("relType").asString();
                relations.add(new EntityRelation(
                        Ids.deterministic(tenantId, "rel", record.get("fromId").asString(),
                                record.get("toId").asString(), relType),
                        tenantId,
                        record.get("fromId").asString(), record.get("fromName").asString(),
                        record.get("toId").asString(), record.get("toName").asString(),
                        RelationKind.fromString(relType), record.get("confidence").asDouble(),
                        List.of(), now));
            }
            return relations;
        }
    }

    @Override
    public void deleteAll(String tenantId) {
        try (Session session = driver.session(sessionConfig)) {
            session.run("MATCH (e:Entity {tenant: $tenant}) DETACH DELETE e",
                    Values.parameters("tenant", tenantId));
        }
    }

    @Override
    public long countRelations(String tenantId) {
        try (Session session = driver.session(sessionConfig)) {
            Result result = session.run(
                    "MATCH (a:Entity {tenant: $tenant})-[r]->(b:Entity) RETURN count(r) AS cnt",
                    Values.parameters("tenant", tenantId));
            return result.hasNext() ? result.next().get("cnt").asLong() : 0;
        }
    }

    /** Whitelist-проверка имени типа связи; неизвестные типы сворачиваются в RELATED_TO. */
    private static String validateRelType(String raw) {
        String type = RelationKind.fromString(raw).name();
        return ALL_RELATION_TYPES.contains(type) ? type : RelationKind.RELATED_TO.name();
    }
}