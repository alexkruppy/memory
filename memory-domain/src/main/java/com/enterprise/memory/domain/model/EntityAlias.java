package com.enterprise.memory.domain.model;

import java.time.Instant;
import java.util.Objects;

/** Сохранённый вариант написания сущности, указывающий на канонический узел графа. */
public record EntityAlias(
        String id,
        String tenantId,
        String entityId,
        String alias,
        String normalizedAlias,
        String sourceId,
        double confidence,
        Instant createdAt) {

    public EntityAlias {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(alias, "alias");
        normalizedAlias = normalizedAlias == null ? alias : normalizedAlias;
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
