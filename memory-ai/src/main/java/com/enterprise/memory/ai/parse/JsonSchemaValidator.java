package com.enterprise.memory.ai.parse;

import com.enterprise.memory.domain.error.MemoryException;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Проверка JSON-ответов LLM по JSON Schema (draft 2020-12) с помощью networknt.
 * Схемы лежат в classpath:schemas и версионируются вместе с промптами.
 */
public class JsonSchemaValidator {

    private static final String SCHEMA_LOCATION = "schemas/";

    private final SchemaRegistry registry =
            SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private final Map<String, Schema> cache = new ConcurrentHashMap<>();

    /** Возвращает список нарушений схемы (пустой список — валидно). */
    public List<String> validate(String schemaName, JsonNode instance) {
        List<Error> errors = schema(schemaName).validate(instance);
        return errors.stream()
                .map(e -> e.getInstanceLocation() + " " + e.getMessage())
                .sorted()
                .toList();
    }

    public Schema schema(String schemaName) {
        return cache.computeIfAbsent(schemaName, name -> {
            String resource = SCHEMA_LOCATION + name;
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
                if (in == null) {
                    throw new MemoryException("SCHEMA_NOT_FOUND", "JSON-схема не найдена: " + resource);
                }
                String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                return registry.getSchema(JsonSupport.mapper().readTree(content));
            } catch (IOException e) {
                throw new MemoryException("SCHEMA_LOAD_FAILED", "Не удалось загрузить схему " + resource, e);
            }
        });
    }
}
