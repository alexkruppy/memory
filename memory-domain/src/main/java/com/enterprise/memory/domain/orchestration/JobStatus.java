package com.enterprise.memory.domain.orchestration;

/** Состояние выполнения конвейера. */
public enum JobStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED
}
