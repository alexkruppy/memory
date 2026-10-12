package com.enterprise.memory.domain.retrieval;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Результат поиска с диагностической информацией о работе компонентов. */
public record RetrievalResult(
        String query,
        List<RetrievedItem> items,
        Instant generatedAt,
        Map<String, Object> diagnostics) {

    public RetrievalResult {
        items = items == null ? List.of() : List.copyOf(items);
        generatedAt = generatedAt == null ? Instant.now() : generatedAt;
        diagnostics = diagnostics == null ? Map.of() : Map.copyOf(diagnostics);
    }

    public static RetrievalResult empty(String query) {
        return new RetrievalResult(query, List.of(), Instant.now(), Map.of());
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }
}
