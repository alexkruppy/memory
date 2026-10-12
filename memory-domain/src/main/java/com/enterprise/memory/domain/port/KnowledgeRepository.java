package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;

import java.util.List;
import java.util.Optional;

/** Хранилище знаний: сущности, факты и связи. */
public interface KnowledgeRepository {

    void saveEntities(String tenantId, List<MemoryEntity> entities);

    void saveFacts(String tenantId, List<MemoryFact> facts);

    void saveRelations(String tenantId, List<EntityRelation> relations);

    List<MemoryEntity> findEntities(String tenantId, int limit);

    Optional<MemoryEntity> findEntity(String tenantId, String entityId);

    Optional<MemoryEntity> findEntityByCanonicalName(String tenantId, String canonicalName);

    List<MemoryFact> findFactsBySubject(String tenantId, String entityId);

    Optional<MemoryFact> findFact(String tenantId, String factId);

    List<MemoryFact> findFactsBySource(String tenantId, String sourceId);

    List<MemoryFact> findAllFacts(String tenantId, int limit);

    List<MemoryFact> searchFacts(String tenantId, String query, int limit);

    List<EntityRelation> findAllRelations(String tenantId, int limit);

    List<EntityRelation> findRelationsByEntity(String tenantId, String entityId);

    long countEntities(String tenantId);

    long countFacts(String tenantId);
}
