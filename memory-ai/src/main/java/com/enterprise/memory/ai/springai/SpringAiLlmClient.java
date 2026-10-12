package com.enterprise.memory.ai.springai;

import com.enterprise.memory.domain.port.LlmPort;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

/**
 * Адаптер LLM через Spring AI ChatClient. Работает с любым провайдером
 * (OpenAI, Ollama), подключённым через соответствующий стартер.
 */
public class SpringAiLlmClient implements LlmPort {

    private final ChatClient chatClient;
    private final String modelId;

    public SpringAiLlmClient(ChatModel chatModel, String modelId) {
        this.chatClient = ChatClient.create(chatModel);
        this.modelId = modelId;
    }

    @Override
    public String modelId() {
        return modelId;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        long start = System.nanoTime();
        String content = chatClient.prompt()
                .system(request.systemPrompt() == null ? "" : request.systemPrompt())
                .user(request.userPrompt() == null ? "" : request.userPrompt())
                .call()
                .content();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        return new LlmResponse(content, modelId, null, null, elapsedMs, false);
    }
}
