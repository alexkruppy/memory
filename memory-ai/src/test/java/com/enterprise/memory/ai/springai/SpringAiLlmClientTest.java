package com.enterprise.memory.ai.springai;

import com.enterprise.memory.domain.port.LlmPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpringAiLlmClientTest {

    @Test
    @DisplayName("Температура и лимит токенов из LlmRequest передаются в ChatOptions")
    void propagatesTemperatureAndMaxTokens() {
        ChatModel chatModel = mock(ChatModel.class);
        ChatOptions defaults = ChatOptions.builder().build();
        when(chatModel.getDefaultOptions()).thenReturn(defaults);
        when(chatModel.getOptions()).thenReturn(defaults);
        when(chatModel.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage("ok")))));

        SpringAiLlmClient client = new SpringAiLlmClient(chatModel, "openai:test-model");
        LlmPort.LlmResponse response = client.complete(new LlmPort.LlmRequest(
                "prompt", "system", "question", 0.6, 321, Map.of("task", "qa"), List.of()));

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(captor.capture());
        ChatOptions options = captor.getValue().getOptions();
        assertThat(options.getTemperature()).isEqualTo(0.6);
        assertThat(options.getMaxTokens()).isEqualTo(321);
        assertThat(response.content()).isEqualTo("ok");
    }
}
