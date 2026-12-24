package com.enterprise.memory.domain.model;

import java.util.Locale;

/** Тип источника поступившего контента. */
public enum SourceType {
    TEXT,
    DOCUMENT,
    AUDIO,
    EMAIL,
    NOTE;

    /** Толерантный разбор значения. Неизвестное значение сворачивается в TEXT. */
    public static SourceType fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return TEXT;
        }
        try {
            return valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return TEXT;
        }
    }
}
