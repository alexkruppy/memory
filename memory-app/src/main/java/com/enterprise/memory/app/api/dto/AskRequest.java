package com.enterprise.memory.app.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Objects;

/**
 * Вопрос к корпоративной памяти. По умолчанию ответ формируется с цитатами;
 * {@code freeStyle=true} включает свободный ответ без поиска по памяти.
 * {@code history} — предыдущие реплики диалога (role=user|assistant), которые
 * бэкенд прикрепляет к запросу к языковой модели.
 */
public record AskRequest(
        @NotBlank @Size(max = 4000) String question,
        Integer topK,
        Boolean freeStyle,
        List<HistoryMessage> history) {

    public AskRequest {
        question = question == null ? "" : question.strip();
        topK = topK == null || topK <= 0 ? 8 : Math.min(topK, 20);
        history = history == null ? List.of() : history.stream()
                .filter(Objects::nonNull)
                .toList();
    }

    /** Совместимый конструктор без явного выбора режима. */
    public AskRequest(String question, Integer topK) {
        this(question, topK, null, null);
    }

    /** Совместимый конструктор без истории диалога. */
    public AskRequest(String question, Integer topK, Boolean freeStyle) {
        this(question, topK, freeStyle, null);
    }

    public boolean freeStyleEnabled() {
        return Boolean.TRUE.equals(freeStyle);
    }

    /** Одна предыдущая реплика диалога. */
    public record HistoryMessage(String role, String content) {
    }
}
