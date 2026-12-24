package com.enterprise.memory.ai.whisper;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Юнит-тесты транспорта Whisper (OpenAI-совместимый /v1/audio/transcriptions). */
class WhisperHttpSpeechToTextAdapterTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<byte[]> lastBody = new AtomicReference<>();
    private volatile int nextStatus = 200;
    private volatile String nextResponse = "{\"text\":\"привет мир\",\"language\":\"ru\"}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/audio/transcriptions", exchange -> {
            lastBody.set(exchange.getRequestBody().readAllBytes());
            byte[] body = nextResponse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(nextStatus, body.length);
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

    private WhisperHttpSpeechToTextAdapter adapter() {
        return new WhisperHttpSpeechToTextAdapter(baseUrl, "Systran/faster-whisper-small", "ru", null, Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("Распознаёт текст и выполняет multipart-запрос с моделью и файлом")
    void transcribes() {
        SpeechToTextPort.TranscriptionRequest request = new SpeechToTextPort.TranscriptionRequest(
                "audio-bytes".getBytes(StandardCharsets.UTF_8), "voice.webm", "audio/webm", "ru", Map.of());

        TranscriptionResult result = adapter().transcribe(request);

        assertThat(result.text()).isEqualTo("привет мир");
        assertThat(result.language()).isEqualTo("ru");
        assertThat(result.provider()).contains("whisper-http");

        String body = new String(lastBody.get(), StandardCharsets.UTF_8);
        assertThat(body).contains("name=\"model\"");
        assertThat(body).contains("Systran/faster-whisper-small");
        assertThat(body).contains("filename=\"voice.webm\"");
        assertThat(body).contains("audio-bytes");
    }

    @Test
    @DisplayName("Язык из запроса переопределяет язык по умолчанию")
    void requestLanguageOverridesConfigured() {
        SpeechToTextPort.TranscriptionRequest request = new SpeechToTextPort.TranscriptionRequest(
                "audio-bytes".getBytes(StandardCharsets.UTF_8), "voice.webm", "audio/webm", "en", Map.of());

        adapter().transcribe(request);

        String body = new String(lastBody.get(), StandardCharsets.UTF_8);
        assertThat(body).contains("name=\"language\"");
        assertThat(body).contains("en");
        // Язык по умолчанию (ru) в запросе не отправляется, так как переопределён подсказкой.
        assertThat(body).doesNotContain("\r\n\r\nru\r\n");
    }

    @Test
    @DisplayName("providerId содержит выбранную модель")
    void providerIdContainsModel() {
        assertThat(adapter().providerId()).isEqualTo("whisper-http:Systran/faster-whisper-small");
    }

    @Test
    @DisplayName("HTTP 500 превращается в retryable MemoryException")
    void serverErrorIsRetryable() {
        nextStatus = 500;
        nextResponse = "boom";
        SpeechToTextPort.TranscriptionRequest request = new SpeechToTextPort.TranscriptionRequest(
                "x".getBytes(StandardCharsets.UTF_8), "a.wav", "audio/wav", "ru", Map.of());

        assertThatThrownBy(() -> adapter().transcribe(request))
                .isInstanceOf(MemoryException.class)
                .satisfies(e -> assertThat(((MemoryException) e).retryable()).isTrue())
                .hasMessageContaining("Whisper");
    }

    @Test
    @DisplayName("Пустое аудио отклоняется без сетевого вызова")
    void emptyAudioRejected() {
        SpeechToTextPort.TranscriptionRequest request = new SpeechToTextPort.TranscriptionRequest(
                new byte[0], "a.wav", "audio/wav", "ru", Map.of());

        assertThatThrownBy(() -> adapter().transcribe(request))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("Пустое аудио");
    }
}
