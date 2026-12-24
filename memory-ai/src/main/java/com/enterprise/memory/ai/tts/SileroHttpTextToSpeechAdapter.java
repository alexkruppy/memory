package com.enterprise.memory.ai.tts;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.TextToSpeechPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Синтез речи через локальный Silero TTS HTTP-сайдкар (см. сервис {@code tts}
 * в docker-compose.yml). Сайдкар возвращает WAV 16-bit PCM; запросы к нему
 * идут только по внутренней Docker-сети.
 */
public class SileroHttpTextToSpeechAdapter implements TextToSpeechPort {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_TEXT_CHARS = 6000;

    private final String baseUrl;
    private final String model;
    private final String defaultVoice;
    private final int sampleRate;
    private final Duration timeout;
    private final HttpClient http;

    public SileroHttpTextToSpeechAdapter(String baseUrl, String model, String defaultVoice,
                                         int sampleRate, Duration timeout) {
        this.baseUrl = stripTrailingSlash(baseUrl == null || baseUrl.isBlank()
                ? "http://localhost:9000" : baseUrl);
        this.model = model == null || model.isBlank() ? "v4_ru" : model;
        this.defaultVoice = defaultVoice == null || defaultVoice.isBlank() ? "baya" : defaultVoice;
        this.sampleRate = sampleRate > 0 ? sampleRate : 48000;
        this.timeout = timeout == null ? Duration.ofSeconds(180) : timeout;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public String providerId() {
        return "silero-http:" + model;
    }

    @Override
    public String voice() {
        return defaultVoice;
    }

    @Override
    public SpeechSynthesisResult synthesize(SpeechSynthesisRequest request) {
        if (request.text().isBlank()) {
            throw new MemoryException("TTS_EMPTY_TEXT", "Пустой текст для озвучки");
        }
        if (request.text().length() > MAX_TEXT_CHARS) {
            throw new MemoryException("TTS_TEXT_TOO_LONG",
                    "Текст для озвучки длиннее " + MAX_TEXT_CHARS + " символов");
        }
        String voice = request.voice() == null ? defaultVoice : request.voice();
        HttpRequest httpRequest = buildRequest(request.text(), voice);
        HttpResponse<byte[]> response = send(httpRequest);
        if (response.statusCode() / 100 != 2) {
            boolean retryable = response.statusCode() >= 500 || response.statusCode() == 429;
            String body = response.body() == null ? ""
                    : new String(response.body(), StandardCharsets.UTF_8);
            throw new MemoryException("TTS_PROVIDER_ERROR",
                    "Silero TTS вернул HTTP " + response.statusCode() + ": " + truncate(body),
                    null, retryable);
        }
        byte[] audio = response.body();
        if (audio == null || audio.length == 0) {
            throw new MemoryException("TTS_EMPTY_AUDIO", "Silero TTS вернул пустой аудиофайл");
        }
        String contentType = response.headers().firstValue("Content-Type").orElse("audio/wav");
        String effectiveVoice = response.headers().firstValue("X-TTS-Voice").orElse(voice);
        return new SpeechSynthesisResult(audio, contentType, effectiveVoice, providerId());
    }

    private HttpRequest buildRequest(String text, String voice) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("text", text);
        payload.put("voice", voice);
        payload.put("sample_rate", sampleRate);
        String json;
        try {
            json = MAPPER.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new MemoryException("TTS_REQUEST_ERROR", "Не удалось сформировать запрос к Silero TTS", e);
        }
        return HttpRequest.newBuilder(URI.create(baseUrl + "/synthesize"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "audio/wav")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new MemoryException("TTS_IO", "Silero TTS недоступен: " + e.getMessage(), e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MemoryException("TTS_INTERRUPTED", "Вызов Silero TTS прерван", e, true);
        }
    }

    private static String stripTrailingSlash(String value) {
        String result = value.strip();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String truncate(String value) {
        String normalized = value == null ? "" : value.replaceAll("\\s+", " ").strip();
        return normalized.length() <= 300 ? normalized : normalized.substring(0, 300) + "…";
    }
}
