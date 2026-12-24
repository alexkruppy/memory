package com.enterprise.memory.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Сущность корпоративной памяти (участник, организация, договор и т.п.). */
public record MemoryEntity(
        String id,
        String tenantId,
        String name,
        String canonicalName,
        EntityKind kind,
        Set<String> aliases,
        Map<String, String> attributes,
        double confidence,
        String sourceId,
        Instant createdAt,
        List<Evidence> evidence) {

    public MemoryEntity {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(name, "name");
        kind = kind == null ? EntityKind.OTHER : kind;
        canonicalName = canonicalName == null ? name : canonicalName;
        aliases = aliases == null ? Set.of() : Set.copyOf(aliases);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
        createdAt = createdAt == null ? Instant.now() : createdAt;
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }
}
