package com.enterprise.memory.domain.model;

import java.util.Locale;
import java.util.Map;

/** Тип связи между сущностями в графе знаний. */
public enum RelationKind {
    PARTY_TO,
    WORKS_FOR,
    REPRESENTS,
    OWNS,
    PAYS,
    SUPERSEDES,
    RELATED_TO,
    MENTIONED_WITH;

    private static final Map<String, RelationKind> ALIASES = Map.ofEntries(
            Map.entry("PARTY_TO", PARTY_TO), Map.entry("SIGNED", PARTY_TO), Map.entry("СТОРОНА", PARTY_TO),
            Map.entry("CONTRACT_PARTY", PARTY_TO),
            Map.entry("WORKS_FOR", WORKS_FOR), Map.entry("EMPLOYEE_OF", WORKS_FOR),
            Map.entry("РАБОТАЕТ_В", WORKS_FOR), Map.entry("EMPLOYED_BY", WORKS_FOR),
            Map.entry("REPRESENTS", REPRESENTS), Map.entry("ПРЕДСТАВЛЯЕТ", REPRESENTS),
            Map.entry("OWNS", OWNS), Map.entry("ВЛАДЕЕТ", OWNS),
            Map.entry("PAYS", PAYS), Map.entry("ПЛАТИТ", PAYS),
            Map.entry("SUPERSEDES", SUPERSEDES), Map.entry("REPLACES", SUPERSEDES),
            Map.entry("RELATED_TO", RELATED_TO), Map.entry("СВЯЗАН_С", RELATED_TO),
            Map.entry("MENTIONED_WITH", MENTIONED_WITH), Map.entry("CO_OCCURS", MENTIONED_WITH));

    public static RelationKind fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return RELATED_TO;
        }
        String key = raw.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return ALIASES.getOrDefault(key, RELATED_TO);
    }

    public static boolean isKnown(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String key = raw.strip().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        return ALIASES.containsKey(key);
    }
}
