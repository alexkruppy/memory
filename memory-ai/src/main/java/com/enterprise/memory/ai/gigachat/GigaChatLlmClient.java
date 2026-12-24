package com.enterprise.memory.ai.gigachat;

import com.enterprise.memory.domain.port.LlmPort;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM-порт поверх GigaChat (Sber): system/user-промпты превращаются в messages,
 * ответ модели — в {@link LlmPort.LlmResponse}. Недетерминирован (real LLM).
 */
public class GigaChatLlmClient implements LlmPort, AutoCloseable {

    private final GigaChatClient client;
    private final GigaChatSettings settings;

    public GigaChatLlmClient(GigaChatClient client, GigaChatSettings settings) {
        this.client = client;
        this.settings = settings;
    }

    @Override
    public String modelId() {
        return "gigachat:" + settings.model();
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        long start = System.nanoTime();
        List<GigaChatClient.Message> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            messages.add(new GigaChatClient.Message("system", request.systemPrompt()));
        }
        for (LlmPort.ChatMessage message : request.history()) {
            if (message == null || message.content().isBlank()) {
                continue;
            }
            if (message.isUser() || message.isAssistant()) {
                messages.add(new GigaChatClient.Message(message.role(), message.content()));
            }
        }
        messages.add(new GigaChatClient.Message("user",
                request.userPrompt() == null ? "" : request.userPrompt()));

        double temperature = request.temperature() != null ? request.temperature() : settings.temperature();
        Integer maxTokens = request.maxTokens() != null ? request.maxTokens() : settings.maxTokens();

        GigaChatClient.ChatResult result = client.chat(messages, temperature, maxTokens);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        String model = result.model() != null && !result.model().isBlank() ? result.model() : modelId();
        return new LlmResponse(result.content(), model, result.promptTokens(), result.completionTokens(),
                elapsedMs, false);
    }

    @Override
    public void close() {
        client.close();
    }
}
