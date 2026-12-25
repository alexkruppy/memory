package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;

import java.util.List;

/** Граф знаний (Neo4j или in-memory реализация). */
public interface GraphPort {

    void upsertEntity(String tenantId, MemoryEntity entity);

    void upsertRelation(String tenantId, EntityRelation relation);

    /** Удаляет узел и все его рёбра; используется при объединении дублей. */
    void deleteEntity(String tenantId, String entityId);

    /** Идентификаторы соседних сущностей на заданной глубине. */
    List<String> neighbors(String tenantId, String entityId, int depth);

    List<EntityRelation> relations(String tenantId, String entityId);

    void deleteAll(String tenantId);

    long countRelations(String tenantId);
}
