package com.enterprise.memory.domain.error;

import java.util.List;

/** Ошибка проверки структурированного ответа LLM или входных данных. */
public class ValidationFailedException extends MemoryException {

    private final List<String> violations;

    public ValidationFailedException(String message, List<String> violations) {
        super("VALIDATION_FAILED", message);
        this.violations = violations == null ? List.of() : List.copyOf(violations);
    }

    public List<String> violations() {
        return violations;
    }
}
