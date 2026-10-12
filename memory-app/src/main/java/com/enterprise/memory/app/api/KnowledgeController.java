package com.enterprise.memory.app.api;

import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Память знаний: сущности, факты и связи текущего тенанта (изоляция по API-ключу). */
@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeController {

    private final KnowledgeRepository knowledge;

    public KnowledgeController(KnowledgeRepository knowledge) {
        this.knowledge = knowledge;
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
}