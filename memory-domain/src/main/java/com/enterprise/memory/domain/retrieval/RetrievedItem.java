package com.enterprise.memory.domain.retrieval;

import java.util.Map;

/**
 * Один элемент результата гибридного поиска. Компонентные оценки позволяют
 * объяснить, за счёт чего элемент попал в выдачу (вектор, текст, граф).
 */
public record RetrievedItem(
        RetrievalItemType itemType,
        String id,
        String title,
        String text,
        double score,
        String sourceId,
        String contentId,
        String locator,
        String quote,
        Map<String, Double> componentScores) {

    public RetrievedItem {
        text = text == null ? "" : text;
        sourceId = sourceId == null ? "" : sourceId;
        quote = quote == null ? "" : quote;
        componentScores = componentScores == null ? Map.of() : Map.copyOf(componentScores);
    }

    public RetrievedItem withScore(double newScore) {
        return new RetrievedItem(itemType, id, title, text, newScore, sourceId, contentId, locator, quote, componentScores);
    }
}
