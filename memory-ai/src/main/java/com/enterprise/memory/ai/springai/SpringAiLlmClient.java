package com.enterprise.memory.ai.springai;

import com.enterprise.memory.domain.port.LlmPort;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;

import java.util.ArrayList;
import java.util.List;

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
        List<Message> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            messages.add(new SystemMessage(request.systemPrompt()));
        }
        for (ChatMessage message : request.history()) {
            if (message == null || message.content().isBlank()) {
                continue;
            }
            if (message.isUser()) {
                messages.add(new UserMessage(message.content()));
            } else if (message.isAssistant()) {
                messages.add(new AssistantMessage(message.content()));
            }
        }
        messages.add(new UserMessage(request.userPrompt() == null ? "" : request.userPrompt()));
        ChatClient.ChatClientRequestSpec spec = chatClient.prompt().messages(messages);
        if (request.temperature() != null || request.maxTokens() != null) {
            ChatOptions.Builder<?> options = ChatOptions.builder();
            if (request.temperature() != null) {
                options.temperature(request.temperature());
            }
            if (request.maxTokens() != null) {
                options.maxTokens(request.maxTokens());
            }
            spec.options(options);
        }
        String content = spec.call().content();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        return new LlmResponse(content, modelId, null, null, elapsedMs, false);
    }
}
