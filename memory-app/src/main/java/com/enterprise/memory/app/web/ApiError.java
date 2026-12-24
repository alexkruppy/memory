package com.enterprise.memory.app.web;

/** Унифицированный ответ об ошибке (RFC 7807-подобный). */
public record ApiError(String code, String message, boolean retryable) {

    public static ApiError of(String code, String message, boolean retryable) {
        return new ApiError(code, message, retryable);
    }
}