package com.enterprise.memory.app.api.dto;

import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.model.SourceType;

import java.util.Map;

/**
 * Тело POST /api/v1/pipeline. Контент принимается текстом; источник идентифицируется
 * sourceId. Тенант всегда берётся из API-ключа, а не из запроса.
 */
public record PipelineRequestDto(
        String sourceId,
        SourceType sourceType,
        String title,
        String text,
        String language,
        Map<String, String> metadata,
        ContractDraftRequest contract,
        Boolean persist,
        Boolean buildContract) {

    public PipelineRequestDto {
        sourceType = sourceType == null ? SourceType.TEXT : sourceType;
        language = language == null ? "ru" : language;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        persist = persist == null ? Boolean.TRUE : persist;
        buildContract = buildContract == null ? Boolean.FALSE : buildContract;
    }
}