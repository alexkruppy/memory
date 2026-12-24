package com.enterprise.memory.app.web;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.error.ValidationFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * Преобразует исключения сервисного слоя в JSON-ошибки.
 * {@code MemoryException} с известными кодами даёт 400/404/502,
 * непредвиденные ошибки — 500 с обрезанным сообщением.
 */
@RestControllerAdvice(basePackages = "com.enterprise.memory.app")
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MemoryException.class)
    public ResponseEntity<ApiError> memory(MemoryException ex) {
        HttpStatus status = statusFor(ex);
        return ResponseEntity.status(status).body(ApiError.of(ex.code(), ex.getMessage(), ex.retryable()));
    }

    @ExceptionHandler(ValidationFailedException.class)
    public ResponseEntity<ApiError> validation(ValidationFailedException ex) {
        return ResponseEntity.badRequest().body(ApiError.of("VALIDATION_FAILED", ex.getMessage(), false));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> beanValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + defaultMessageOf(f))
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest().body(ApiError.of("VALIDATION_FAILED", message, false));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> unreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiError.of("BAD_REQUEST", "Некорректное тело запроса", false));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> illegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(ApiError.of("BAD_REQUEST", ex.getMessage(), false));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> uploadTooLarge(
            org.springframework.web.multipart.MaxUploadSizeExceededException ex) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ApiError.of("PAYLOAD_TOO_LARGE", "Файл слишком большой", false));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception ex) {
        log.error("Необработанная ошибка", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiError.of("INTERNAL_ERROR", "Внутренняя ошибка сервиса", true));
    }

    private static HttpStatus statusFor(MemoryException ex) {
        return switch (ex.code()) {
            case "CONTENT_NOT_FOUND", "ENTITY_NOT_FOUND", "FACT_NOT_FOUND", "DRAFT_NOT_FOUND" ->
                    HttpStatus.NOT_FOUND;
            case "INGESTION_ERROR" -> HttpStatus.UNPROCESSABLE_ENTITY;
            case "INVALID_CREDENTIALS", "UNAUTHORIZED", "TOKEN_INVALID" -> HttpStatus.UNAUTHORIZED;
            case "USER_NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "AI_PROVIDER_MISSING", "EMBEDDING_PROVIDER_MISSING", "STT_PROVIDER_MISSING",
                    "TTS_PROVIDER_MISSING", "TTS_PROVIDER_ERROR", "TTS_IO", "TTS_INTERRUPTED",
                    "TTS_EMPTY_AUDIO" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
    }

    private static String defaultMessageOf(FieldError error) {
        return error.getDefaultMessage() == null ? "некорректное значение" : error.getDefaultMessage();
    }
}