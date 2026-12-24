package com.enterprise.memory.app.support;

import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.domain.port.AuditPort;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;

/** Сервис записи событий аудита с контекстом текущего тенанта/актора. */
@Service
public class AuditService {

    private final AuditPort audit;

    public AuditService(AuditPort audit) {
        this.audit = audit;
    }

    public void record(String action, String resourceType, String resourceId, String outcome,
                       Map<String, Object> details) {
        String tenantId = TenantContext.tenantId();
        String actor = TenantContext.actor();
        audit.record(new AuditPort.AuditEvent(
                com.enterprise.memory.domain.support.Ids.random(),
                tenantId == null ? "system" : tenantId,
                actor == null ? "anonymous" : actor,
                action, resourceType, resourceId, outcome, Instant.now(),
                details == null ? Map.of() : details));
    }
}