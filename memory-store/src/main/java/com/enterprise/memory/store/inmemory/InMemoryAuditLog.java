package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.port.AuditPort;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** In-memory журнал аудита с лимитом размера на тенанта. */
public class InMemoryAuditLog implements AuditPort {

    private final Map<String, List<AuditEvent>> byTenant = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    public void record(AuditEvent event) {
        List<AuditEvent> bucket = byTenant.computeIfAbsent(event.tenantId(), k -> new ArrayList<>());
        synchronized (bucket) {
            bucket.add(event);
            if (bucket.size() > 1000) {
                bucket.subList(0, bucket.size() - 1000).clear();
            }
        }
    }

    @Override
    public List<AuditEvent> recent(String tenantId, int limit) {
        List<AuditEvent> bucket = byTenant.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<AuditEvent> snapshot;
        synchronized (bucket) {
            snapshot = new ArrayList<>(bucket);
        }
        snapshot.sort(Comparator.comparing(AuditEvent::timestamp).reversed());
        int size = Math.min(limit <= 0 ? 50 : limit, snapshot.size());
        return List.copyOf(snapshot.subList(0, size));
    }
}