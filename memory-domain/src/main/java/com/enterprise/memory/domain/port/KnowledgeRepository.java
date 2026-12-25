package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.model.EntityAlias;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;

import java.time.Instant;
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

    /** Факты, где сущность указана субъектом или объектом. */
    List<MemoryFact> findFactsByEntity(String tenantId, String entityId);

    Optional<MemoryFact> findFact(String tenantId, String factId);

    List<MemoryFact> findFactsBySource(String tenantId, String sourceId);

    List<MemoryFact> findAllFacts(String tenantId, int limit);

    List<MemoryFact> searchFacts(String tenantId, String query, int limit);

    List<EntityRelation> findAllRelations(String tenantId, int limit);

    List<EntityRelation> findRelationsByEntity(String tenantId, String entityId);

    long countEntities(String tenantId);

    long countFacts(String tenantId);

    /** Алиасы по нормализованному написанию; может вернуться несколько сущностей для омонимов. */
    List<EntityAlias> findEntityAliases(String tenantId, String normalizedAlias);

    void saveEntityAliases(String tenantId, List<EntityAlias> aliases);

    Optional<EntityMergeCandidate> findMergeCandidate(String tenantId, String candidateId);

    List<EntityMergeCandidate> findMergeCandidates(String tenantId, String status, int limit);

    void saveMergeCandidates(String tenantId, List<EntityMergeCandidate> candidates);

    void updateMergeCandidateStatus(String tenantId, String candidateId, String status, Instant resolvedAt);

    /**
     * Переносит факты, связи, алиасы и доказательства исходной сущности в целевую,
     * удаляет исходный узел и возвращает объединённую целевую сущность.
     */
    Optional<MemoryEntity> mergeEntities(String tenantId, String sourceEntityId, String targetEntityId);
}
