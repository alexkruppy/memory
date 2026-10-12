package com.enterprise.memory.domain.orchestration;

/** Тип шага конвейера обработки. */
public enum StepType {
    INGEST,
    INTERPRET,
    PERSIST,
    INDEX,
    RETRIEVE,
    DRAFT
}
