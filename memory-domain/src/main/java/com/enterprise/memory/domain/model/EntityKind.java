package com.enterprise.memory.domain.model;

import java.util.Locale;
import java.util.Map;

/** Категория сущности в памяти организации. */
public enum EntityKind {
    PERSON,
    ORGANIZATION,
    CONTRACT,
    DATE,
    MONEY,
    LOCATION,
    PRODUCT,
    ROLE,
    DOCUMENT,
    OTHER;

    private static final Map<String, EntityKind> ALIASES = Map.ofEntries(
            Map.entry("PERSON", PERSON), Map.entry("PER", PERSON), Map.entry("ФИО", PERSON),
            Map.entry("ЧЕЛОВЕК", PERSON), Map.entry("PERSON_NAME", PERSON),
            Map.entry("ORG", ORGANIZATION), Map.entry("ORGANIZATION", ORGANIZATION),
            Map.entry("COMPANY", ORGANIZATION), Map.entry("ОРГАНИЗАЦИЯ", ORGANIZATION),
            Map.entry("ЮРЛИЦО", ORGANIZATION), Map.entry("LEGAL_ENTITY", ORGANIZATION),
            Map.entry("CONTRACT", CONTRACT), Map.entry("AGREEMENT", CONTRACT),
            Map.entry("ДОГОВОР", CONTRACT), Map.entry("DOCUMENT", DOCUMENT), Map.entry("ДОКУМЕНТ", DOCUMENT),
            Map.entry("DATE", DATE), Map.entry("ДАТА", DATE),
            Map.entry("MONEY", MONEY), Map.entry("AMOUNT", MONEY), Map.entry("СУММА", MONEY),
            Map.entry("LOCATION", LOCATION), Map.entry("PLACE", LOCATION), Map.entry("МЕСТО", LOCATION),
            Map.entry("PRODUCT", PRODUCT), Map.entry("ПРОДУКТ", PRODUCT), Map.entry("ТОВАР", PRODUCT),
            Map.entry("ROLE", ROLE), Map.entry("POSITION", ROLE), Map.entry("ДОЛЖНОСТЬ", ROLE),
            Map.entry("MISC", OTHER), Map.entry("OTHER", OTHER), Map.entry("ДРУГОЕ", OTHER));

    /** Толерантный разбор значения, пришедшего от LLM. Неизвестное значение сворачивается в OTHER. */
    public static EntityKind fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return OTHER;
        }
        String key = raw.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return ALIASES.getOrDefault(key, OTHER);
    }

    public static boolean isKnown(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String key = raw.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return ALIASES.containsKey(key);
    }
}
