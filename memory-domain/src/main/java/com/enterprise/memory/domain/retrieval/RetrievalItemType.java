package com.enterprise.memory.domain.retrieval;

import java.util.Locale;

/** Тип элемента результата поиска. */
public enum RetrievalItemType {
    CONTENT,
    ENTITY,
    FACT;

    /** Толерантный разбор значения из хранилища. */
    public static RetrievalItemType fromName(String raw) {
        if (raw == null || raw.isBlank()) {
            return CONTENT;
        }
        try {
            return valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return CONTENT;
        }
    }
}
