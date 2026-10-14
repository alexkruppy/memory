package com.enterprise.memory.store.jdbc;

import com.enterprise.memory.domain.port.AuditPort;
import com.enterprise.memory.store.json.StoreJson;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Реляционная реализация журнала аудита. */
public class JdbcAuditLog implements AuditPort {

    private final JdbcTemplate jdbc;

    public JdbcAuditLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(AuditEvent event) {
        jdbc.update("""
                        INSERT INTO memory_audit_event (event_id, tenant_id, actor, action, resource_type,
                            resource_id, outcome, details, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                event.id(), event.tenantId(), event.actor(), event.action(), event.resourceType(),
                event.resourceId(), event.outcome(), StoreJson.write(event.details()),
                OffsetDateTime.ofInstant(event.timestamp(), ZoneOffset.UTC));
    }

    @Override
    public List<AuditEvent> recent(String tenantId, int limit) {
        return jdbc.query("""
                        SELECT event_id, tenant_id, actor, action, resource_type, resource_id, outcome,
                            details, occurred_at
                        FROM memory_audit_event
                        WHERE tenant_id = ?
                        ORDER BY occurred_at DESC LIMIT ?
                        """,
                (rs, rowNum) -> {
                    String details = rs.getString("details");
                    Map<String, Object> map = details == null || details.isBlank()
                            ? Map.of()
                            : StoreJson.read(details, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                            });
                    return new AuditEvent(
                            rs.getString("event_id"), rs.getString("tenant_id"), rs.getString("actor"),
                            rs.getString("action"), rs.getString("resource_type"), rs.getString("resource_id"),
                            rs.getString("outcome"), rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                            map == null ? Map.of() : map);
                },
                tenantId, limit);
    }
}