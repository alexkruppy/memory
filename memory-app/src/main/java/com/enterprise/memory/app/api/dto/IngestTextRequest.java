package com.enterprise.memory.app.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

/** Приём текстового контента (заметки, письма, вставки текста). */
public record IngestTextRequest(
        @NotBlank @Size(max = 128) String sourceId,
        @Size(max = 300) String title,
        @NotBlank @Size(max = 1_000_000) String text,
        @Size(max = 8) String language,
        Map<String, String> metadata) {

    public IngestTextRequest {
        language = language == null ? "ru" : language;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }
}