package com.enterprise.memory.domain.error;

/** Ошибка приёма и нормализации контента. */
public class IngestionException extends MemoryException {

    public IngestionException(String message) {
        super("INGESTION_FAILED", message);
    }

    public IngestionException(String message, Throwable cause) {
        super("INGESTION_FAILED", message, cause);
    }
}
