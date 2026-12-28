package com.enterprise.memory.ai.gigachat;

import com.enterprise.memory.domain.error.MemoryException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Транспорт GigaChat: получение OAuth access_token и вызов /chat/completions.
 * Токен кэшируется и обновляется автоматически; при 401 выполняется повторная аутентификация.
 */
public class GigaChatClient implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final String USER_AGENT = "TAIMGEN/1.0";

    private final GigaChatSettings settings;
    private final HttpClient http;
    private final AtomicReference<CachedToken> token = new AtomicReference<>();

    public GigaChatClient(GigaChatSettings settings) {
        this.settings = settings;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.connectTimeout())
                .sslContext(GigaChatTls.sslContext(settings.caResource(), settings.insecureTls()))
                .build();
    }

    public record Message(String role, String content) {
    }

    public record ChatResult(String content, String model, Integer promptTokens, Integer completionTokens) {
    }

    public ChatResult chat(List<Message> messages, double temperature, Integer maxTokens) {
        return chat(messages, temperature, maxTokens, true);
    }

    private ChatResult chat(List<Message> messages, double temperature, Integer maxTokens, boolean retryOnAuth) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(settings.baseUrl() + "/chat/completions"))
                .timeout(settings.requestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer " + accessToken())
                .POST(HttpRequest.BodyPublishers.ofString(chatBody(messages, temperature, maxTokens),
                        StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = send(request, "chat");
        if (response.statusCode() == 401 && retryOnAuth) {
            token.set(null);
            return chat(messages, temperature, maxTokens, false);
        }
        if (response.statusCode() / 100 != 2) {
            throw httpError("GIGACHAT_CHAT_FAILED", "Запрос GigaChat /chat/completions не удался", response);
        }
        try {
            JsonNode root = MAPPER.readTree(response.body());
            JsonNode message = root.path("choices").path(0).path("message");
            JsonNode usage = root.path("usage");
            return new ChatResult(
                    message.path("content").asText(""),
                    root.path("model").asText(settings.model()),
                    usage.hasNonNull("prompt_tokens") ? usage.get("prompt_tokens").asInt() : null,
                    usage.hasNonNull("completion_tokens") ? usage.get("completion_tokens").asInt() : null);
        } catch (IOException e) {
            throw new MemoryException("GIGACHAT_RESPONSE_INVALID", "Не удалось разобрать ответ GigaChat", e, true);
        }
    }

    private String chatBody(List<Message> messages, double temperature, Integer maxTokens) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("model", settings.model());
        ArrayNode array = root.putArray("messages");
        for (Message message : messages) {
            ObjectNode node = array.addObject();
            node.put("role", message.role());
            node.put("content", message.content() == null ? "" : message.content());
        }
        if (temperature >= 0) {
            root.put("temperature", temperature);
        }
        if (maxTokens != null && maxTokens > 0) {
            root.put("max_tokens", maxTokens);
        }
        return root.toString();
    }

    private String accessToken() {
        CachedToken current = token.get();
        if (isFresh(current)) {
            return current.value();
        }
        synchronized (this) {
            current = token.get();
            if (isFresh(current)) {
                return current.value();
            }
            CachedToken fresh = fetchToken();
            token.set(fresh);
            return fresh.value();
        }
    }

    private static boolean isFresh(CachedToken current) {
        return current != null && Instant.now().isBefore(current.expiresAt().minusSeconds(60));
    }

    private CachedToken fetchToken() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(settings.authUrl()))
                .timeout(settings.requestTimeout())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .header("RqUID", UUID.randomUUID().toString())
                .header("Authorization", "Basic " + settings.credentials())
                .POST(HttpRequest.BodyPublishers.ofString("scope=" + settings.scope(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = send(request, "oauth");
        if (response.statusCode() / 100 != 2) {
            throw httpError("GIGACHAT_AUTH_FAILED", "Аутентификация в GigaChat (OAuth) не удалась", response);
        }
        try {
            JsonNode root = MAPPER.readTree(response.body());
            String value = root.path("access_token").asText("");
            if (value.isBlank()) {
                throw new MemoryException("GIGACHAT_AUTH_FAILED",
                        "GigaChat не вернул access_token", null, false);
            }
            long expiresAt = root.path("expires_at").asLong(0);
            Instant expiry = expiresAt > 0 ? Instant.ofEpochMilli(expiresAt) : Instant.now().plusSeconds(1500);
            return new CachedToken(value, expiry);
        } catch (IOException e) {
            throw new MemoryException("GIGACHAT_AUTH_FAILED", "Не удалось разобрать ответ OAuth GigaChat", e, true);
        }
    }

    private HttpResponse<String> send(HttpRequest request, String operation) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MemoryException("GIGACHAT_" + operation.toUpperCase() + "_IO",
                    "Сетевая ошибка GigaChat (" + operation + "): " + e.getMessage(), e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MemoryException("GIGACHAT_" + operation.toUpperCase() + "_INTERRUPTED",
                    "Вызов GigaChat прерван (" + operation + ")", e, true);
        }
    }

    private static MemoryException httpError(String code, String message, HttpResponse<String> response) {
        int status = response.statusCode();
        boolean retryable = status >= 500 || status == 429;
        String detail = response.body() == null ? "" : response.body();
        if (detail.length() > 500) {
            detail = detail.substring(0, 500);
        }
        return new MemoryException(code, message + " (HTTP " + status + "): " + detail, null, retryable);
    }

    @Override
    public void close() {
        try {
            http.close();
        } catch (RuntimeException ignored) {
            // HttpClient.close() не должен бросать; игнорируем на всякий случай
        }
    }

    private record CachedToken(String value, Instant expiresAt) {
    }
}
