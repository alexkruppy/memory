package com.enterprise.memory.app.api.dto;

import java.util.List;

/** Сохранённый контекст одного режима страницы «Ответы». */
public record AskHistoryResponse(String mode, List<Message> messages) {

    public AskHistoryResponse {
        messages = messages == null ? List.of() : List.copyOf(messages);
    }

    public record Message(String role, String content) {
    }
}
