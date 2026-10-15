package com.enterprise.memory.app.api.dto;

import com.enterprise.memory.domain.dto.ContractDraftRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * Тело {@code POST /api/v1/ingest/text}: приём текста по каналу «текст» и запуск
 * сквозного конвейера. Идентификатор источника необязателен — сгенерируется автоматически.
 */
public record ChannelTextRequest(
        @Size(max = 128) String sourceId,
        @Size(max = 300) String title,
        @NotBlank @Size(max = 1_000_000) String text,
        @Size(max = 8) String language,
        Map<String, String> metadata,
        ContractDraftRequest contract,
        Boolean buildContract) {

    public ChannelTextRequest {
        language = language == null || language.isBlank() ? "ru" : language;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        buildContract = buildContract != null && buildContract;
    }
}
