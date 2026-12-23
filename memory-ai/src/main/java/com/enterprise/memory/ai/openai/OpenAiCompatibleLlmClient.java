package com.enterprise.memory.ai.openai;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.LlmPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

/**
 * LLM-порт для OpenAI-совместимых API (OpenScale и аналоги).
 * <p>
 * Использует {@code /chat/completions} напрямую и принудительно HTTP/1.1:
 * в некоторых сетях HTTP/2-соединения к Cloudflare зависают на потоковой
 * передаче ответа, тогда как обычный HTTP/1.1 работает стабильно.
 * <p>
 * Для OpenScale запрос сжимается gzip: без сжатия запросы с телом около 4 КБ
 * и больше зависают на Cloudflare/OpenScale, а сжатый JSON проходит штатно.
 * Ответ читается инкрементально и завершается по закрытию JSON-объекта, потому
 * что Cloudflare иногда не присылает финальный нулевой chunk.
 */
public class OpenAiCompatibleLlmClient implements LlmPort, AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final String reasoningEffort;
    private final double temperature;
    private final int maxTokens;
    private final Duration requestTimeout;
    private final boolean gzipRequest;
    private final int maxAttempts;
    private final HttpClient http;
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "openai-compatible-stream-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    public OpenAiCompatibleLlmClient(String baseUrl, String apiKey, String model, String reasoningEffort,
                                     double temperature, int maxTokens,
                                     Duration connectTimeout, Duration requestTimeout) {
        this(baseUrl, apiKey, model, reasoningEffort, temperature, maxTokens,
                connectTimeout, requestTimeout, false, 3);
    }

    public OpenAiCompatibleLlmClient(String baseUrl, String apiKey, String model, String reasoningEffort,
                                     double temperature, int maxTokens,
                                     Duration connectTimeout, Duration requestTimeout,
                                     boolean gzipRequest) {
        this(baseUrl, apiKey, model, reasoningEffort, temperature, maxTokens,
                connectTimeout, requestTimeout, gzipRequest, 3);
    }

    public OpenAiCompatibleLlmClient(String baseUrl, String apiKey, String model, String reasoningEffort,
                                     double temperature, int maxTokens,
                                     Duration connectTimeout, Duration requestTimeout,
                                     boolean gzipRequest, int maxAttempts) {
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "deepseek/deepseek-v4.1-flash" : model.trim();
        this.reasoningEffort = reasoningEffort == null ? "" : reasoningEffort.trim();
        this.temperature = temperature;
        this.maxTokens = maxTokens > 0 ? maxTokens : 8192;
        this.requestTimeout = requestTimeout == null ? Duration.ofSeconds(40) : requestTimeout;
        this.gzipRequest = gzipRequest;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout == null ? Duration.ofSeconds(10) : connectTimeout)
                .build();
    }

    @Override
    public String modelId() {
        return model;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        long start = System.nanoTime();
        List<Message> messages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            messages.add(new Message("system", request.systemPrompt()));
        }
        for (LlmPort.ChatMessage message : request.history()) {
            if (message == null || message.content().isBlank()) {
                continue;
            }
            if (message.isUser() || message.isAssistant()) {
                messages.add(new Message(message.role(), message.content()));
            }
        }
        messages.add(new Message("user", request.userPrompt() == null ? "" : request.userPrompt()));

        double effectiveTemperature = request.temperature() != null ? request.temperature() : temperature;
        int effectiveMaxTokens = Math.max(maxTokens,
                request.maxTokens() == null ? 0 : request.maxTokens());

        MemoryException lastFailure = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return completeOnce(messages, effectiveTemperature, effectiveMaxTokens, start);
            } catch (MemoryException e) {
                lastFailure = e;
                if (!e.retryable() || attempt >= maxAttempts) {
                    throw e;
                }
                try {
                    Thread.sleep(300L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw lastFailure == null
                ? new MemoryException("OPENAI_COMPATIBLE_CHAT_FAILED",
                "Запрос к OpenAI-совместимому API /chat/completions не удался", null, true)
                : lastFailure;
    }

    private LlmResponse completeOnce(List<Message> messages, double effectiveTemperature,
                                     int effectiveMaxTokens, long start) {
        byte[] payload = chatBody(messages, effectiveTemperature, effectiveMaxTokens)
                .getBytes(StandardCharsets.UTF_8);
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + apiKey);
        if (gzipRequest) {
            payload = gzip(payload);
            requestBuilder.header("Content-Encoding", "gzip");
        }
        HttpRequest httpRequest = requestBuilder
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();

        SentResponse response = send(httpRequest, "chat");
        if (response.statusCode() / 100 != 2) {
            throw httpError("OPENAI_COMPATIBLE_CHAT_FAILED",
                    "Запрос к OpenAI-совместимому API /chat/completions не удался", response);
        }

        try {
            JsonNode root = MAPPER.readTree(response.body());
            JsonNode choice = root.path("choices").path(0);
            JsonNode message = choice.path("message");
            JsonNode usage = root.path("usage");
            String content = message.path("content").asText("");
            if (content.isBlank()) {
                String finishReason = choice.path("finish_reason").asText("");
                throw new MemoryException("OPENAI_COMPATIBLE_EMPTY_RESPONSE",
                        "OpenAI-совместимый API вернул пустой ответ"
                                + (finishReason.isBlank() ? "" : " (finish_reason=" + finishReason + ")"),
                        null, true);
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            String responseModel = root.path("model").asText("");
            return new LlmResponse(
                    content.strip(),
                    responseModel.isBlank() ? model : responseModel,
                    usage.hasNonNull("prompt_tokens") ? usage.get("prompt_tokens").asInt() : null,
                    usage.hasNonNull("completion_tokens") ? usage.get("completion_tokens").asInt() : null,
                    elapsedMs,
                    false);
        } catch (IOException e) {
            throw new MemoryException("OPENAI_COMPATIBLE_RESPONSE_INVALID",
                    "Не удалось разобрать ответ OpenAI-совместимого API", e, true);
        }
    }

    private String chatBody(List<Message> messages, double effectiveTemperature, int effectiveMaxTokens) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("model", model);
        ArrayNode array = root.putArray("messages");
        for (Message message : messages) {
            ObjectNode node = array.addObject();
            node.put("role", message.role());
            node.put("content", message.content() == null ? "" : message.content());
        }
        if (effectiveTemperature >= 0) {
            root.put("temperature", effectiveTemperature);
        }
        if (effectiveMaxTokens > 0) {
            root.put("max_tokens", effectiveMaxTokens);
        }
        if (!reasoningEffort.isBlank()) {
            root.put("reasoning_effort", reasoningEffort);
        }
        return root.toString();
    }

    private static byte[] gzip(byte[] payload) {
        try {
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
                gzip.write(payload);
            }
            return compressed.toByteArray();
        } catch (IOException e) {
            throw new MemoryException("OPENAI_COMPATIBLE_GZIP_FAILED",
                    "Не удалось сжать запрос к OpenAI-совместимому API", e, false);
        }
    }

    private SentResponse send(HttpRequest request, String operation) {
        long attemptStartNanos = System.nanoTime();
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new MemoryException("OPENAI_COMPATIBLE_" + operation.toUpperCase() + "_IO",
                    "Сетевая ошибка OpenAI-совместимого API (" + operation + "): " + e.getMessage(),
                    e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MemoryException("OPENAI_COMPATIBLE_" + operation.toUpperCase() + "_INTERRUPTED",
                    "Вызов OpenAI-совместимого API прерван (" + operation + ")", e, true);
        }

        InputStream stream = response.body();
        long timeoutMillis = Math.max(1_000L, requestTimeout.toMillis());
        long elapsedMillis = (System.nanoTime() - attemptStartNanos) / 1_000_000L;
        long remainingMillis = timeoutMillis - elapsedMillis;
        if (remainingMillis <= 0) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // Поток уже закрыт.
            }
            throw new MemoryException("OPENAI_COMPATIBLE_" + operation.toUpperCase() + "_TIMEOUT",
                    "Таймаут ответа OpenAI-совместимого API (" + operation + ")", null, true);
        }
        AtomicBoolean timedOut = new AtomicBoolean(false);
        // Watchdog добивает оставшееся время попытки, а не добавляет второй полный таймаут
        // поверх ожидания заголовков: общий лимит попытки остаётся requestTimeout.
        ScheduledFuture<?> timeoutTask = watchdog.schedule(() -> {
            timedOut.set(true);
            try {
                stream.close();
            } catch (IOException ignored) {
                // Соединение уже закрыто.
            }
        }, remainingMillis, TimeUnit.MILLISECONDS);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        try {
            while (true) {
                int read;
                try {
                    read = stream.read(buffer);
                } catch (IOException e) {
                    if (timedOut.get()) {
                        throw new MemoryException("OPENAI_COMPATIBLE_" + operation.toUpperCase() + "_TIMEOUT",
                                "Таймаут чтения ответа OpenAI-совместимого API (" + operation + ")",
                                e, true);
                    }
                    throw new MemoryException("OPENAI_COMPATIBLE_" + operation.toUpperCase() + "_IO",
                            "Сетевая ошибка чтения ответа OpenAI-совместимого API (" + operation + "): "
                                    + e.getMessage(), e, true);
                }
                if (read < 0) {
                    break;
                }
                if (read == 0) {
                    continue;
                }
                body.write(buffer, 0, read);
                // Cloudflare/OpenScale может не присылать завершающий нулевой chunk
                // при Transfer-Encoding: chunked. Но сам JSON-ответ уже пришёл целиком,
                // поэтому прекращаем чтение, как только объект JSON закрыт.
                if (isCompleteJsonObject(body.toByteArray())) {
                    break;
                }
            }
        } finally {
            timeoutTask.cancel(true);
            try {
                stream.close();
            } catch (IOException ignored) {
                // Поток уже закрыт.
            }
        }
        return new SentResponse(response.statusCode(), body.toString(StandardCharsets.UTF_8));
    }

    private static boolean isCompleteJsonObject(byte[] bytes) {
        int depth = 0;
        boolean started = false;
        boolean inString = false;
        boolean escaped = false;
        for (byte value : bytes) {
            char c = (char) (value & 0xff);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                started = true;
                depth++;
            } else if (c == '}') {
                depth--;
                if (started && depth == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static MemoryException httpError(String code, String message, SentResponse response) {
        int status = response.statusCode();
        boolean retryable = status >= 500 || status == 429 || status == 408;
        String detail = response.body() == null ? "" : response.body();
        if (detail.length() > 500) {
            detail = detail.substring(0, 500);
        }
        return new MemoryException(code, message + " (HTTP " + status + "): " + detail, null, retryable);
    }

    private static String stripTrailingSlash(String value) {
        String result = value == null ? "" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result.isBlank() ? "https://api.openscale.so/v1" : result;
    }

    @Override
    public void close() {
        try {
            http.close();
        } catch (RuntimeException ignored) {
            // HttpClient.close() не должен бросать; игнорируем на всякий случай.
        }
        watchdog.shutdownNow();
    }

    private record Message(String role, String content) {
    }

    private record SentResponse(int statusCode, String body) {
    }
}
