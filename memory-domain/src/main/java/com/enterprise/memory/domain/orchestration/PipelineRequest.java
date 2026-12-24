package com.enterprise.memory.domain.orchestration;

import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.model.SourceType;

import java.util.List;
import java.util.Map;

/**
 * Входные данные сквозного сценария: принять контент, извлечь знания,
 * проиндексировать, найти релевантное и при необходимости подготовить черновик.
 */
public record PipelineRequest(
        String tenantId,
        String sourceId,
        SourceType sourceType,
        String title,
        String text,
        Map<String, String> metadata,
        ContractDraftRequest contractRequest,
        boolean buildContract,
        boolean persist) {

    public PipelineRequest {
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public static PipelineRequest text(String tenantId, String sourceId, String title, String text) {
        return new PipelineRequest(tenantId, sourceId, SourceType.TEXT, title, text, Map.of(), null, false, true);
    }
}
