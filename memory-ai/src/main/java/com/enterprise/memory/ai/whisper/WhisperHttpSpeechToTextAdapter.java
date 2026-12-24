package com.enterprise.memory.ai.whisper;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Распознавание речи через самодостаточный Whisper-сервис с OpenAI-совместимым API
 * ({@code POST /v1/audio/transcriptions}). Совместим с faster-whisper-server и аналогами,
 * разворачиваемыми в Docker рядом с приложением (см. сервис {@code whisper} в compose).
 */
public class WhisperHttpSpeechToTextAdapter implements SpeechToTextPort {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String model;
    private final String language;
    private final String apiKey;
    private final Duration timeout;
    private final HttpClient http;

    public WhisperHttpSpeechToTextAdapter(String baseUrl, String model, String language, String apiKey,
                                          Duration timeout) {
        this.baseUrl = stripTrailingSlash(baseUrl == null || baseUrl.isBlank() ? "http://localhost:8000" : baseUrl);
        this.model = model == null || model.isBlank() ? "whisper-1" : model;
        this.language = language;
        this.apiKey = apiKey;
        this.timeout = timeout == null ? Duration.ofSeconds(120) : timeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public String providerId() {
        return "whisper-http:" + model;
    }

    @Override
    public TranscriptionResult transcribe(TranscriptionRequest request) {
        if (request.audio().length == 0) {
            throw new MemoryException("STT_EMPTY_AUDIO", "Пустое аудио: нечего распознавать");
        }
        String boundary = "----memory" + UUID.randomUUID().toString().replace("-", "");
        byte[] body = multipartBody(boundary, request);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/audio/transcriptions"))
                .timeout(timeout)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        HttpResponse<String> response = send(builder.build());
        if (response.statusCode() / 100 != 2) {
            boolean retryable = response.statusCode() >= 500 || response.statusCode() == 429;
            throw new MemoryException("STT_PROVIDER_ERROR",
                    "Whisper вернул HTTP " + response.statusCode() + ": " + truncate(response.body()),
                    null, retryable);
        }
        try {
            JsonNode node = MAPPER.readTree(response.body());
            String text = node.path("text").asText("");
            String detected = node.path("language").asText("");
            String effectiveLanguage = !detected.isBlank() ? detected
                    : (request.languageHint() != null && !request.languageHint().isBlank() ? request.languageHint()
                    : (language != null && !language.isBlank() ? language : "und"));
            List<Segment> segments = parseSegments(node.path("segments"));
            Duration duration = parseDuration(node.path("duration"), segments);
            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("model", model);
            metadata.put("provider", providerId());
            return new TranscriptionResult(text, effectiveLanguage, 1.0, providerId(), duration, segments, metadata);
        } catch (IOException e) {
            throw new MemoryException("STT_RESPONSE_INVALID", "Не удалось разобрать ответ Whisper", e, true);
        }
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MemoryException("STT_IO", "Whisper недоступен: " + e.getMessage(), e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MemoryException("STT_INTERRUPTED", "Вызов Whisper прерван", e, true);
        }
    }

    private byte[] multipartBody(String boundary, TranscriptionRequest request) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            writeField(out, boundary, "model", model);
            String effectiveLanguage = request.languageHint() != null && !request.languageHint().isBlank()
                    ? request.languageHint()
                    : language;
            if (effectiveLanguage != null && !effectiveLanguage.isBlank()) {
                writeField(out, boundary, "language", effectiveLanguage);
            }
            // verbose_json возвращает таймкоды сегментов — нужны для аудио/видео чанкинга по времени.
            writeField(out, boundary, "response_format", "verbose_json");
            writeField(out, boundary, "timestamp_granularities[]", "segment");
            writeField(out, boundary, "temperature", "0");

            String filename = request.filename() == null || request.filename().isBlank()
                    ? "audio.webm" : request.filename();
            String contentType = request.contentType() == null || request.contentType().isBlank()
                    ? "application/octet-stream" : request.contentType();
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(request.audio());
            out.write("\r\n".getBytes(StandardCharsets.UTF_8));
            out.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MemoryException("STT_REQUEST_FAILED", "Не удалось собрать запрос к Whisper", e);
        }
        return out.toByteArray();
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static List<Segment> parseSegments(JsonNode array) {
        if (array == null || !array.isArray()) {
            return List.of();
        }
        List<Segment> segments = new ArrayList<>();
        int index = 0;
        for (JsonNode node : array) {
            String text = node.path("text").asText("").strip();
            if (text.isBlank()) {
                continue;
            }
            long startMs = Math.max(0, Math.round(node.path("start").asDouble(0.0) * 1000.0));
            long endMs = Math.max(startMs, Math.round(node.path("end").asDouble(0.0) * 1000.0));
            segments.add(Segment.audio(index++, text,
                    Duration.ofMillis(startMs), Duration.ofMillis(endMs), null));
        }
        return segments;
    }

    private static Duration parseDuration(JsonNode node, List<Segment> segments) {
        double seconds = node.isNumber() ? node.asDouble() : 0.0;
        if (seconds > 0) {
            return Duration.ofMillis(Math.round(seconds * 1000.0));
        }
        if (!segments.isEmpty()) {
            return segments.get(segments.size() - 1).end();
        }
        return null;
    }

    private static String stripTrailingSlash(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() > 300 ? value.substring(0, 300) : value;
    }
}
