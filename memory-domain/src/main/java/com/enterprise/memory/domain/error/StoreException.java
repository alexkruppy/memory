package com.enterprise.memory.domain.error;

/** Ошибка уровня хранилища. */
public class StoreException extends MemoryException {

    public StoreException(String message, Throwable cause) {
        super("STORE_FAILED", message, cause, true);
    }

    public StoreException(String message) {
        super("STORE_FAILED", message);
    }
}
