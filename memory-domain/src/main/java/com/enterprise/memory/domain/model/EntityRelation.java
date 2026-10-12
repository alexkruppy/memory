package com.enterprise.memory.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Связь между двумя сущностями графа знаний. */
public record EntityRelation(
        String id,
        String tenantId,
        String fromEntityId,
        String fromEntityName,
        String toEntityId,
        String toEntityName,
        RelationKind kind,
        double confidence,
        List<Evidence> evidence,
        Instant createdAt) {

    public EntityRelation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(fromEntityId, "fromEntityId");
        Objects.requireNonNull(toEntityId, "toEntityId");
        kind = kind == null ? RelationKind.RELATED_TO : kind;
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
