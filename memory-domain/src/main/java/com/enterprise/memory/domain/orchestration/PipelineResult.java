package com.enterprise.memory.domain.orchestration;

import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.retrieval.RetrievalResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Итог выполнения сквозного сценария. */
public record PipelineResult(
        String jobId,
        String tenantId,
        JobStatus status,
        String contentId,
        List<StepOutcome> steps,
        Map<String, Object> extractionSummary,
        RetrievalResult retrieval,
        ContractDraft contractDraft,
        List<String> errors,
        Instant startedAt,
        Instant finishedAt) {

    public PipelineResult {
        steps = steps == null ? List.of() : List.copyOf(steps);
        extractionSummary = extractionSummary == null ? Map.of() : Map.copyOf(extractionSummary);
        errors = errors == null ? List.of() : List.copyOf(errors);
        startedAt = startedAt == null ? Instant.now() : startedAt;
        finishedAt = finishedAt == null ? Instant.now() : finishedAt;
    }

    public long durationMs() {
        return finishedAt.toEpochMilli() - startedAt.toEpochMilli();
    }
}
