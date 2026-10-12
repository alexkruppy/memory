package com.enterprise.memory.domain.orchestration;

import java.util.Map;

/** Результат выполнения одного шага. */
public record StepOutcome(
        PlanStep step,
        JobStatus status,
        String message,
        long durationMs,
        Map<String, Object> detail) {

    public StepOutcome {
        detail = detail == null ? Map.of() : Map.copyOf(detail);
    }

    public static StepOutcome completed(PlanStep step, String message, long durationMs, Map<String, Object> detail) {
        return new StepOutcome(step, JobStatus.COMPLETED, message, durationMs, detail);
    }

    public static StepOutcome failed(PlanStep step, String message, long durationMs) {
        return new StepOutcome(step, JobStatus.FAILED, message, durationMs, Map.of());
    }
}
