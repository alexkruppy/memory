package com.enterprise.memory.ai.parse;

import com.enterprise.memory.domain.error.AiInvocationException;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Утилиты работы с JSON: единый ObjectMapper и защитная очистка ответа LLM. */
public final class JsonSupport {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Необязательные поля (например, value у факта) не сериализуются как null:
            // схема их не требует, а null-значения только засоряют контракт.
            .changeDefaultPropertyInclusion(inclusion ->
                    JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
            .build();

    private JsonSupport() {
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JacksonException e) {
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
        } catch (JacksonException e) {
            throw new AiInvocationException("Некорректный JSON в ответе модели: " + e.getMessage(), e, true);
        }
    }
}
