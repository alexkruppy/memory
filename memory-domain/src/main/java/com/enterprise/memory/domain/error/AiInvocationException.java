package com.enterprise.memory.domain.error;

/** Ошибка вызова LLM (таймаут, недоступность провайдера, некорректный ответ). */
public class AiInvocationException extends MemoryException {

    public AiInvocationException(String message) {
        super("AI_INVOCATION_FAILED", message, null, true);
    }

    public AiInvocationException(String message, Throwable cause, boolean retryable) {
        super("AI_INVOCATION_FAILED", message, cause, retryable);
    }

    public AiInvocationException(String message, Throwable cause) {
        this(message, cause, true);
    }
}
