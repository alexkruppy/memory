package com.enterprise.memory.app.api;

import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.knowledge.EntityMergeService;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Память знаний: сущности, факты, связи и проверка дублей текущего тенанта. */
@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeController {

    private final KnowledgeRepository knowledge;
    private final EntityMergeService mergeService;
    private final AuditService audit;

    public KnowledgeController(KnowledgeRepository knowledge, EntityMergeService mergeService, AuditService audit) {
        this.knowledge = knowledge;
        this.mergeService = mergeService;
        this.audit = audit;
    }

    @GetMapping("/entities")
    public List<MemoryEntity> entities(@RequestParam(defaultValue = "100") int limit) {
        return knowledge.findEntities(TenantContext.tenantId(), limit);
    }

    @GetMapping("/entities/{entityId}")
    public MemoryEntity entity(@PathVariable String entityId) {
        return knowledge.findEntity(TenantContext.tenantId(), entityId)
                .orElseThrow(() -> new MemoryException("ENTITY_NOT_FOUND", "Сущность не найдена: " + entityId));
    }

    @GetMapping("/entities/{entityId}/facts")
    public List<MemoryFact> factsOfEntity(@PathVariable String entityId) {
        return knowledge.findFactsBySubject(TenantContext.tenantId(), entityId);
    }

    @GetMapping("/facts")
    public List<MemoryFact> facts(@RequestParam(defaultValue = "100") int limit,
                                  @RequestParam(required = false) String query,
                                  @RequestParam(required = false) String sourceId) {
        if (StringUtils.hasText(query)) {
            return knowledge.searchFacts(TenantContext.tenantId(), query, limit);
        }
        if (StringUtils.hasText(sourceId)) {
            return knowledge.findFactsBySource(TenantContext.tenantId(), sourceId);
        }
        return knowledge.findAllFacts(TenantContext.tenantId(), limit);
    }

    @GetMapping("/facts/{factId}")
    public MemoryFact fact(@PathVariable String factId) {
        return knowledge.findFact(TenantContext.tenantId(), factId)
                .orElseThrow(() -> new MemoryException("FACT_NOT_FOUND", "Факт не найден: " + factId));
    }

    @GetMapping("/relations")
    public List<EntityRelation> relations(@RequestParam(defaultValue = "100") int limit,
                                          @RequestParam(required = false) String entityId) {
        if (StringUtils.hasText(entityId)) {
            return knowledge.findRelationsByEntity(TenantContext.tenantId(), entityId);
        }
        return knowledge.findAllRelations(TenantContext.tenantId(), limit);
    }

    @GetMapping("/merge-candidates")
    public List<EntityMergeCandidate> mergeCandidates(@RequestParam(defaultValue = "PENDING") String status,
                                                       @RequestParam(defaultValue = "100") int limit) {
        return mergeService.candidates(TenantContext.tenantId(), status, limit);
    }

    @PostMapping("/merge-candidates/scan")
    public EntityMergeService.ScanResult scanMergeCandidates() {
        EntityMergeService.ScanResult result = mergeService.scan(TenantContext.tenantId());
        audit.record("entity.merge.scan", "memory_entity", null, "success",
                Map.of("entitiesScanned", result.entitiesScanned(), "candidatesFound", result.candidatesFound()));
        return result;
    }

    @PostMapping("/merge-candidates/{candidateId}/approve")
    public EntityMergeCandidate approveMerge(@PathVariable String candidateId) {
        EntityMergeCandidate result = mergeService.approve(TenantContext.tenantId(), candidateId);
        audit.record("entity.merge.approve", "entity_merge_candidate", candidateId, "success",
                Map.of("sourceEntityId", result.sourceEntityId(), "targetEntityId", result.targetEntityId(),
                        "score", result.score()));
        return result;
    }

    @PostMapping("/merge-candidates/{candidateId}/reject")
    public EntityMergeCandidate rejectMerge(@PathVariable String candidateId) {
        EntityMergeCandidate result = mergeService.reject(TenantContext.tenantId(), candidateId);
        audit.record("entity.merge.reject", "entity_merge_candidate", candidateId, "success",
                Map.of("sourceEntityId", result.sourceEntityId(), "targetEntityId", result.targetEntityId()));
        return result;
    }

    /** Прямое объединение: source переносится в target. Используется для ручного исправления и миграции. */
    @PostMapping("/entities/{sourceEntityId}/merge/{targetEntityId}")
    public Map<String, Object> mergeEntities(@PathVariable String sourceEntityId,
                                             @PathVariable String targetEntityId) {
        MemoryEntity merged = mergeService.merge(TenantContext.tenantId(), sourceEntityId, targetEntityId);
        audit.record("entity.merge.direct", "memory_entity", targetEntityId, "success",
                Map.of("sourceEntityId", sourceEntityId, "mergedName", merged.name()));
        return Map.of("merged", true, "sourceEntityId", sourceEntityId, "targetEntityId", targetEntityId,
                "entity", merged);
    }
}
