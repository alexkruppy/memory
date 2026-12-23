package com.enterprise.memory.ai.openai;

import com.enterprise.memory.domain.port.LlmPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Проверяет, что история диалога реально попадает в messages запроса /chat/completions. */
class OpenAiCompatibleLlmClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"ok\"}}],\"model\":\"test-model\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    @DisplayName("History передаётся в OpenAI-совместимый API между system и текущим user")
    void sendsHistoryAsMessages() throws Exception {
        LlmPort.LlmRequest request = new LlmPort.LlmRequest(
                "free-style", "system-rule", "А как меня зовут?", 0.7, 900,
                Map.of("task", "free-answer"),
                List.of(LlmPort.ChatMessage.user("Меня зовут Алексей"),
                        LlmPort.ChatMessage.assistant("Приятно познакомиться, Алексей!"),
                        new LlmPort.ChatMessage("system", "не должно попасть в запрос")));

        try (OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(
                baseUrl + "/v1", "test-key", "deepseek/deepseek-v4.1-flash", "none",
                0.7, 900, Duration.ofSeconds(2), Duration.ofSeconds(5), false, 1)) {
            LlmPort.LlmResponse response = client.complete(request);
            assertThat(response.content()).isEqualTo("ok");
        }

        JsonNode root = MAPPER.readTree(lastBody.get());
        JsonNode messages = root.path("messages");
        assertThat(messages).hasSize(4);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("system");
        assertThat(messages.get(0).path("content").asText()).isEqualTo("system-rule");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(1).path("content").asText()).isEqualTo("Меня зовут Алексей");
        assertThat(messages.get(2).path("role").asText()).isEqualTo("assistant");
        assertThat(messages.get(2).path("content").asText()).isEqualTo("Приятно познакомиться, Алексей!");
        assertThat(messages.get(3).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(3).path("content").asText()).isEqualTo("А как меня зовут?");
    }
}
