package com.enterprise.memory.app.api.dto;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ответ ассистента с цитатами из найденных материалов. */
public record AskResponse(
        String question,
        String answer,
        String model,
        boolean deterministic,
        List<Citation> citations,
        Map<String, Object> diagnostics) {

    public AskResponse {
        citations = citations == null ? List.of() : List.copyOf(citations);
        Map<String, Object> copy = new LinkedHashMap<>();
        if (diagnostics != null) {
            diagnostics.forEach((k, v) -> {
                if (v != null) {
                    copy.put(k, v);
                }
            });
        }
        diagnostics = Map.copyOf(copy);
    }

    /** Один процитированный фрагмент памяти. */
    public record Citation(
            int index,
            String itemType,
            String title,
            String sourceId,
            String contentId,
            String locator,
            String quote,
            String text,
            double score) {
    }
}
