package com.enterprise.memory.domain.orchestration;

import java.util.Map;

/** Запланированный шаг конвейера. */
public record PlanStep(
        int index,
        StepType type,
        String description,
        Map<String, Object> parameters) {

    public PlanStep {
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }

    public static PlanStep of(int index, StepType type, String description) {
        return new PlanStep(index, type, description, Map.of());
    }
}
