package com.enterprise.memory.app.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Вопрос к корпоративной памяти (ответ формируется с цитатами). */
public record AskRequest(
        @NotBlank @Size(max = 4000) String question,
        Integer topK) {

    public AskRequest {
        question = question == null ? "" : question.strip();
        topK = topK == null || topK <= 0 ? 8 : Math.min(topK, 20);
    }
}
