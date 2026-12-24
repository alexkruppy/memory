package com.enterprise.memory.domain.error;

/** Сущность или ресурс не найдены. */
public class NotFoundException extends MemoryException {

    public NotFoundException(String resourceType, String id) {
        super("NOT_FOUND", resourceType + " не найден: " + id);
    }

    public NotFoundException(String message) {
        super("NOT_FOUND", message);
    }
}
