package com.enterprise.memory.domain.port;

import java.util.List;
import java.util.Map;

/**
 * Порт вызова языковой модели. Реализации: адаптер Spring AI (OpenAI/Ollama)
 * и детерминированный локальный интерпретатор.
 */
public interface LlmPort {

    String modelId();

    LlmResponse complete(LlmRequest request);

    /** Признак того, что ответы детерминированы (используется для отключения AI-дополнений). */
    default boolean deterministic() {
        return false;
    }

    record LlmRequest(
            String task,
            String systemPrompt,
            String userPrompt,
            Double temperature,
            Integer maxTokens,
            Map<String, Object> attributes) {

        public LlmRequest {
            attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
        }

        public static LlmRequest of(String task, String systemPrompt, String userPrompt) {
            return new LlmRequest(task, systemPrompt, userPrompt, null, null, Map.of());
        }
    }

    record LlmResponse(
            String content,
            String model,
            Integer promptTokens,
            Integer completionTokens,
            long latencyMs,
            boolean deterministic) {

        public static LlmResponse of(String content, String model, boolean deterministic) {
            return new LlmResponse(content, model, null, null, 0, deterministic);
        }
    }
}
