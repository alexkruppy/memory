package com.enterprise.memory.domain.port;

import java.util.List;
import java.util.Map;
import java.util.Objects;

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
            Map<String, Object> attributes,
            List<ChatMessage> history) {

        public LlmRequest {
            attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
            history = history == null ? List.of() : history.stream()
                    .filter(Objects::nonNull)
                    .toList();
        }

        /** Совместимый конструктор для запросов без истории диалога. */
        public LlmRequest(String task, String systemPrompt, String userPrompt,
                          Double temperature, Integer maxTokens, Map<String, Object> attributes) {
            this(task, systemPrompt, userPrompt, temperature, maxTokens, attributes, List.of());
        }

        public static LlmRequest of(String task, String systemPrompt, String userPrompt) {
            return new LlmRequest(task, systemPrompt, userPrompt, null, null, Map.of(), List.of());
        }
    }

    /** Одна реплика предыдущего диалога, которую нужно передать модели. */
    record ChatMessage(String role, String content) {

        public ChatMessage {
            role = role == null ? "" : role.strip().toLowerCase(java.util.Locale.ROOT);
            content = content == null ? "" : content.strip();
        }

        public static ChatMessage user(String content) {
            return new ChatMessage("user", content);
        }

        public static ChatMessage assistant(String content) {
            return new ChatMessage("assistant", content);
        }

        public boolean isUser() {
            return "user".equals(role);
        }

        public boolean isAssistant() {
            return "assistant".equals(role);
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
