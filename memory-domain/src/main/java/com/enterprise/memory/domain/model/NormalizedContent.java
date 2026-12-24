package com.enterprise.memory.domain.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Унифицированное представление поступившего контента после нормализации.
 * Создаётся модулем ingestion (текст, документ, аудио) и используется всеми
 * последующими шагами: интерпретацией, сохранением знаний и поиском.
 */
public record NormalizedContent(
        String contentId,
        String tenantId,
        String sourceId,
        SourceType sourceType,
        String title,
        String text,
        String language,
        Instant createdAt,
        Map<String, String> metadata,
        List<Segment> segments) {

    public NormalizedContent {
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(sourceType, "sourceType");
        text = text == null ? "" : text.strip();
        language = language == null ? "und" : language;
        createdAt = createdAt == null ? Instant.now() : createdAt;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        segments = segments == null ? List.of() : List.copyOf(segments);
    }

    public int characterCount() {
        return text.length();
    }
}
