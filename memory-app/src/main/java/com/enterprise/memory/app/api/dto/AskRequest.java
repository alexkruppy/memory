package com.enterprise.memory.app.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Objects;

/**
 * Вопрос к корпоративной памяти. По умолчанию ответ формируется с цитатами;
 * {@code freeStyle=true} включает свободный ответ без поиска по памяти.
 * {@code history} — предыдущие реплики диалога (role=user|assistant), которые
 * бэкенд прикрепляет к запросу к языковой модели.
 * {@code temperature} — необязательная температура ответа LLM (0.0–2.0).
 */
public record AskRequest(
        @NotBlank @Size(max = 4000) String question,
        Integer topK,
        Boolean freeStyle,
        List<HistoryMessage> history,
        @DecimalMin("0.0") @DecimalMax("2.0") Double temperature) {

    public AskRequest {
        question = question == null ? "" : question.strip();
        topK = topK == null || topK <= 0 ? 8 : Math.min(topK, 20);
        history = history == null ? List.of() : history.stream()
                .filter(Objects::nonNull)
                .toList();
    }

    /** Совместимый конструктор без явного выбора режима. */
    public AskRequest(String question, Integer topK) {
        this(question, topK, null, null, null);
    }

    /** Совместимый конструктор без истории диалога. */
    public AskRequest(String question, Integer topK, Boolean freeStyle) {
        this(question, topK, freeStyle, null, null);
    }

    /** Совместимый конструктор без температуры. */
    public AskRequest(String question, Integer topK, Boolean freeStyle, List<HistoryMessage> history) {
        this(question, topK, freeStyle, history, null);
    }

    public boolean freeStyleEnabled() {
        return Boolean.TRUE.equals(freeStyle);
    }

    /** Одна предыдущая реплика диалога. */
    public record HistoryMessage(String role, String content) {
    }
}
