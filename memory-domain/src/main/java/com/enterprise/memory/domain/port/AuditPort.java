package com.enterprise.memory.domain.port;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Порт аудита действий пользователей и системных событий. */
public interface AuditPort {

    void record(AuditEvent event);

    List<AuditEvent> recent(String tenantId, int limit);

    record AuditEvent(
            String id,
            String tenantId,
            String actor,
            String action,
            String resourceType,
            String resourceId,
            String outcome,
            Instant timestamp,
            Map<String, Object> details) {

        public AuditEvent {
            timestamp = timestamp == null ? Instant.now() : timestamp;
            details = details == null ? Map.of() : Map.copyOf(details);
        }

        public static AuditEvent of(String tenantId, String actor, String action, String resourceType,
                                    String resourceId, String outcome) {
            return new AuditEvent(java.util.UUID.randomUUID().toString(), tenantId, actor, action, resourceType,
                    resourceId, outcome, Instant.now(), Map.of());
        }
    }
}
