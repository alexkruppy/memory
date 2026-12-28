package com.enterprise.memory.ai.gigachat;

import com.enterprise.memory.domain.error.MemoryException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Тесты транспорта GigaChat на встроенном JDK HTTP-сервере (без внешней сети). */
class GigaChatClientTest {

    private HttpServer server;
    private String base;
    private final AtomicInteger authCalls = new AtomicInteger();
    private final AtomicInteger chatCalls = new AtomicInteger();
    private volatile int chatStatus = 200;
    private volatile int unauthorizedOnce = 0;
    private volatile String lastChatBody;
    private volatile String lastUserAgent;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth", this::handleAuth);
        server.createContext("/chat/completions", this::handleChat);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void handleAuth(HttpExchange exchange) throws IOException {
        authCalls.incrementAndGet();
        String body = "{\"access_token\":\"tok-" + authCalls.get()
                + "\",\"expires_at\":" + (System.currentTimeMillis() + 3_600_000L) + "}";
        send(exchange, 200, body);
    }

    private void handleChat(HttpExchange exchange) throws IOException {
        chatCalls.incrementAndGet();
        lastChatBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        lastUserAgent = exchange.getRequestHeaders().getFirst("User-Agent");
        if (unauthorizedOnce > 0) {
            unauthorizedOnce--;
            send(exchange, 401, "{\"status\":401,\"message\":\"unauthorized\"}");
            return;
        }
        if (chatStatus != 200) {
            send(exchange, chatStatus, "{\"status\":" + chatStatus + ",\"message\":\"err\"}");
            return;
        }
        send(exchange, 200, "{\"model\":\"GigaChat-2:test\",\"choices\":["
                + "{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"ok\\\":true}\"}}],"
                + "\"usage\":{\"prompt_tokens\":11,\"completion_tokens\":5}}");
    }

    private void send(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private GigaChatSettings settings() {
        return new GigaChatSettings(base + "/oauth", base, "cred", "GIGACHAT_API_PERS", "GigaChat-2",
                -1, null, Duration.ofSeconds(5), Duration.ofSeconds(5), false, "gigachat/ru-trusted-ca.pem");
    }

    @Test
    void bundledCaResourceLoads() {
        // Проверяет, что российский корневой CA присутствует и корректно парсится.
        assertThat(GigaChatTls.sslContext("gigachat/ru-trusted-ca.pem", false)).isNotNull();
    }

    @Test
    void chatReturnsContentModelAndUsage() {
        try (GigaChatClient client = new GigaChatClient(settings())) {
            GigaChatClient.ChatResult result = client.chat(
                    List.of(new GigaChatClient.Message("user", "привет")), 0.0, 10);
            assertThat(result.content()).isEqualTo("{\"ok\":true}");
            assertThat(result.model()).isEqualTo("GigaChat-2:test");
            assertThat(result.promptTokens()).isEqualTo(11);
            assertThat(result.completionTokens()).isEqualTo(5);
        }
    }

    @Test
    void oauthTokenIsCachedAcrossChats() {
        try (GigaChatClient client = new GigaChatClient(settings())) {
            client.chat(List.of(new GigaChatClient.Message("user", "a")), 0.0, null);
            client.chat(List.of(new GigaChatClient.Message("user", "b")), 0.0, null);
        }
        assertThat(authCalls).hasValue(1);
        assertThat(chatCalls).hasValue(2);
    }

    @Test
    void reauthenticatesOnUnauthorized() {
        unauthorizedOnce = 1;
        try (GigaChatClient client = new GigaChatClient(settings())) {
            GigaChatClient.ChatResult result = client.chat(
                    List.of(new GigaChatClient.Message("user", "x")), 0.0, null);
            assertThat(result.content()).isEqualTo("{\"ok\":true}");
        }
        assertThat(authCalls).hasValue(2);
        assertThat(chatCalls).hasValue(2);
    }

    @Test
    void retryableFlagForServerErrors() {
        chatStatus = 500;
        try (GigaChatClient client = new GigaChatClient(settings())) {
            assertThatThrownBy(() -> client.chat(List.of(new GigaChatClient.Message("user", "x")), 0.0, null))
                    .isInstanceOf(MemoryException.class)
                    .satisfies(e -> assertThat(((MemoryException) e).retryable()).isTrue());
        }
    }

    @Test
    void nonRetryableFlagForAuthErrors() {
        chatStatus = 400;
        try (GigaChatClient client = new GigaChatClient(settings())) {
            assertThatThrownBy(() -> client.chat(List.of(new GigaChatClient.Message("user", "x")), 0.0, null))
                    .isInstanceOf(MemoryException.class)
                    .satisfies(e -> assertThat(((MemoryException) e).retryable()).isFalse());
        }
    }

    @Test
    void llmClientMapsSystemAndUserPrompts() {
        try (GigaChatClient client = new GigaChatClient(settings())) {
            GigaChatLlmClient llm = new GigaChatLlmClient(client, settings());
            var response = llm.complete(new com.enterprise.memory.domain.port.LlmPort.LlmRequest(
                    "knowledge-extraction", "system-rule", "user-text", 0.0, 123, java.util.Map.of()));
            assertThat(response.content()).isEqualTo("{\"ok\":true}");
            assertThat(response.deterministic()).isFalse();
            assertThat(response.model()).isEqualTo("GigaChat-2:test");
            assertThat(lastUserAgent).isEqualTo(GigaChatClient.USER_AGENT);
            assertThat(lastChatBody).contains("\"role\":\"system\"").contains("system-rule")
                    .contains("\"role\":\"user\"").contains("user-text").contains("\"max_tokens\":123");
        }
    }

    @Test
    void defaultsUseNewApiBaseUrl() {
        GigaChatSettings defaults = new GigaChatSettings(null, null, "cred", null, null,
                -1, null, null, null, false, null);
        assertThat(defaults.baseUrl()).isEqualTo("https://api.giga.chat/v1");
        assertThat(defaults.authUrl()).isEqualTo("https://ngw.devices.sberbank.ru:9443/api/v2/oauth");
    }

    @Test
    void missingCredentialsRejected() {
        assertThatThrownBy(() -> new GigaChatSettings(
                "http://x/oauth", "http://x", "", "GIGACHAT_API_PERS", "GigaChat-2",
                -1, null, Duration.ofSeconds(1), Duration.ofSeconds(1), false, "gigachat/ru-trusted-ca.pem"))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("ключ");
    }
}
