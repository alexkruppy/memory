package com.enterprise.memory.app.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Запрос синтеза речи: текст ответа и необязательный голос Silero. */
public record TtsRequest(
        @NotBlank(message = "текст не должен быть пустым")
        @Size(max = 6000, message = "текст длиннее 6000 символов")
        String text,
        @Size(max = 32, message = "голос слишком длинный")
        String voice) {

    public TtsRequest {
        text = text == null ? "" : text.strip();
        voice = voice == null || voice.isBlank() ? null : voice.strip();
    }
}
