package com.enterprise.memory.ai.parse;

import com.enterprise.memory.domain.error.ValidationFailedException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Строгий разбор структурированного вывода LLM: сначала JSON Schema,
 * затем привязка к DTO (неизвестные поля запрещены).
 */
public class AiOutputParser {

    private final JsonSchemaValidator schemaValidator;

    public AiOutputParser(JsonSchemaValidator schemaValidator) {
        this.schemaValidator = schemaValidator;
    }

    public <T> T parse(String raw, String schemaName, Class<T> type) {
        JsonNode node = JsonSupport.readTree(raw);
        List<String> violations = new ArrayList<>();
        if (schemaName != null && !schemaName.isBlank()) {
            violations.addAll(schemaValidator.validate(schemaName, node));
        }
        if (!violations.isEmpty()) {
            throw new ValidationFailedException(
                    "Ответ модели не соответствует JSON Schema " + schemaName, violations);
        }
        try {
            return JsonSupport.mapper().treeToValue(node, type);
        } catch (JsonProcessingException e) {
            throw new ValidationFailedException(
                    "Ответ модели не удалось привязать к " + type.getSimpleName() + ": " + e.getOriginalMessage(),
                    List.of(e.getOriginalMessage() == null ? e.getMessage() : e.getOriginalMessage()));
        }
    }
}
