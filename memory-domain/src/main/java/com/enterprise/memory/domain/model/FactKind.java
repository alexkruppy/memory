package com.enterprise.memory.domain.model;

import java.util.Locale;
import java.util.Map;

/** Категория факта — атомарного утверждения о сущности. */
public enum FactKind {
    PARTY,
    OBLIGATION,
    AMOUNT,
    TERM,
    DEADLINE,
    CONDITION,
    CONTACT,
    ROLE,
    STATUS,
    LOCATION,
    MISC;

    private static final Map<String, FactKind> ALIASES = Map.ofEntries(
            Map.entry("PARTY", PARTY), Map.entry("СТОРОНА", PARTY), Map.entry("УЧАСТНИК", PARTY),
            Map.entry("OBLIGATION", OBLIGATION), Map.entry("ОБЯЗАННОСТЬ", OBLIGATION),
            Map.entry("DUTY", OBLIGATION), Map.entry("ОБЯЗАТЕЛЬСТВО", OBLIGATION),
            Map.entry("AMOUNT", AMOUNT), Map.entry("MONEY", AMOUNT), Map.entry("СУММА", AMOUNT),
            Map.entry("PRICE", AMOUNT), Map.entry("ЦЕНА", AMOUNT), Map.entry("PAYMENT", AMOUNT),
            Map.entry("TERM", TERM), Map.entry("СРОК", TERM), Map.entry("DURATION", TERM),
            Map.entry("DEADLINE", DEADLINE), Map.entry("ДЕДЛАЙН", DEADLINE), Map.entry("ДАТА", DEADLINE),
            Map.entry("CONDITION", CONDITION), Map.entry("УСЛОВИЕ", CONDITION),
            Map.entry("CONTACT", CONTACT), Map.entry("КОНТАКТ", CONTACT),
            Map.entry("ROLE", ROLE), Map.entry("ДОЛЖНОСТЬ", ROLE), Map.entry("POSITION", ROLE),
            Map.entry("STATUS", STATUS), Map.entry("СТАТУС", STATUS),
            Map.entry("LOCATION", LOCATION), Map.entry("АДРЕС", LOCATION), Map.entry("МЕСТО", LOCATION),
            Map.entry("MISC", MISC), Map.entry("OTHER", MISC), Map.entry("ДРУГОЕ", MISC));

    public static FactKind fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return MISC;
        }
        String key = raw.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return ALIASES.getOrDefault(key, MISC);
    }

    public static boolean isKnown(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String key = raw.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return ALIASES.containsKey(key);
    }
}
