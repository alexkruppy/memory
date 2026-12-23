package com.enterprise.memory.app.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Вопрос к корпоративной памяти. По умолчанию ответ формируется с цитатами;
 * {@code freeStyle=true} включает свободный ответ без поиска по памяти.
 */
public record AskRequest(
        @NotBlank @Size(max = 4000) String question,
        Integer topK,
        Boolean freeStyle) {

    public AskRequest {
        question = question == null ? "" : question.strip();
        topK = topK == null || topK <= 0 ? 8 : Math.min(topK, 20);
    }

    /** Совместимый конструктор без явного выбора режима. */
    public AskRequest(String question, Integer topK) {
        this(question, topK, null);
    }

    public boolean freeStyleEnabled() {
        return Boolean.TRUE.equals(freeStyle);
    }
}
