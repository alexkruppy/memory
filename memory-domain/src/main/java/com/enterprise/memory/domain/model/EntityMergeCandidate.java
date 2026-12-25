package com.enterprise.memory.domain.model;

import java.time.Instant;
import java.util.Objects;

/** Кандидат на объединение двух сущностей, ожидающий подтверждения или отклонения. */
public record EntityMergeCandidate(
        String id,
        String tenantId,
        String sourceEntityId,
        String sourceName,
        String sourceKind,
        String targetEntityId,
        String targetName,
        String targetKind,
        double score,
        String reason,
        String status,
        Instant createdAt,
        Instant resolvedAt) {

    public static final String PENDING = "PENDING";
    public static final String MERGED = "MERGED";
    public static final String REJECTED = "REJECTED";

    public EntityMergeCandidate {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(sourceEntityId, "sourceEntityId");
        Objects.requireNonNull(targetEntityId, "targetEntityId");
        sourceKind = sourceKind == null ? EntityKind.OTHER.name() : sourceKind;
        targetKind = targetKind == null ? EntityKind.OTHER.name() : targetKind;
        sourceName = sourceName == null ? sourceEntityId : sourceName;
        targetName = targetName == null ? targetEntityId : targetName;
        reason = reason == null ? "" : reason;
        status = status == null ? PENDING : status;
        score = Math.max(0.0, Math.min(1.0, score));
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }
}
