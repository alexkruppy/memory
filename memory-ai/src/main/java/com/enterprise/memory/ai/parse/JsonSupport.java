package com.enterprise.memory.ai.parse;

import com.enterprise.memory.domain.error.AiInvocationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** Утилиты работы с JSON: единый ObjectMapper и защитная очистка ответа LLM. */
public final class JsonSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            // Jackson 2 не поддерживает java.time без явной регистрации JavaTimeModule.
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Необязательные поля (например, value у факта) не сериализуются как null:
            // схема их не требует, а null-значения только засоряют контракт.
            .setDefaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL));

    private JsonSupport() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new AiInvocationException("Не удалось сериализовать объект в JSON", e, false);
        }
    }

    /**
     * Извлекает JSON-объект из ответа модели: убирает markdown-ограждения и пояснения
     * до/после первого сбалансированного объекта.
     */
    public static String extractJsonObject(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new AiInvocationException("Пустой ответ модели", null, true);
        }
        String text = raw.strip();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                text = text.substring(firstNewline + 1, lastFence).strip();
            }
        }
        int start = text.indexOf('{');
        if (start < 0) {
            throw new AiInvocationException("В ответе модели отсутствует JSON-объект", null, true);
        }
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return text.substring(start, i + 1);
                }
            }
        }
        throw new AiInvocationException("Незавершённый JSON-объект в ответе модели", null, true);
    }

    public static JsonNode readTree(String raw) {
        try {
            return MAPPER.readTree(extractJsonObject(raw));
        } catch (JsonProcessingException e) {
            throw new AiInvocationException("Некорректный JSON в ответе модели: " + e.getMessage(), e, true);
        }
    }
}
