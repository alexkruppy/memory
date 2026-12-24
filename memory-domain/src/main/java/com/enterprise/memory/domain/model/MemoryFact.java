package com.enterprise.memory.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Факт — атомарное утверждение о сущности. Хранится с доказательствами,
 * что позволяет строить черновики договоров со ссылками на источники.
 */
public record MemoryFact(
        String id,
        String tenantId,
        String subjectId,
        String subjectName,
        String predicate,
        FactKind kind,
        String objectText,
        String objectEntityId,
        String value,
        Instant validFrom,
        Instant validTo,
        double confidence,
        String sourceId,
        Instant createdAt,
        List<Evidence> evidence) {

    public MemoryFact {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(predicate, "predicate");
        kind = kind == null ? FactKind.MISC : kind;
        objectText = objectText == null ? "" : objectText.strip();
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        createdAt = createdAt == null ? Instant.now() : createdAt;
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }
}
