package com.enterprise.memory.domain.error;

/** Базовое исключение платформы памяти с машиночитаемым кодом. */
public class MemoryException extends RuntimeException {

    private final String code;
    private final boolean retryable;

    public MemoryException(String code, String message) {
        this(code, message, null, false);
    }

    public MemoryException(String code, String message, Throwable cause) {
        this(code, message, cause, false);
    }

    public MemoryException(String code, String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.code = code;
        this.retryable = retryable;
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
