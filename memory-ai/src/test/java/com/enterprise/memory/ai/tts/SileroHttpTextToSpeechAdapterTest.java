package com.enterprise.memory.ai.tts;

import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.TextToSpeechPort;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Юнит-тесты HTTP-адаптера Silero TTS. */
class SileroHttpTextToSpeechAdapterTest {

    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<byte[]> nextResponse = new AtomicReference<>("RIFF-test-wav".getBytes(StandardCharsets.UTF_8));
    private volatile int nextStatus = 200;
    private volatile String nextContentType = "audio/wav";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/synthesize", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = nextResponse.get();
            exchange.getResponseHeaders().add("Content-Type", nextContentType);
            exchange.getResponseHeaders().add("X-TTS-Voice", "baya");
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

    private SileroHttpTextToSpeechAdapter adapter() {
        return new SileroHttpTextToSpeechAdapter(baseUrl, "v4_ru", "baya", 48000, Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("Отправляет текст, голос и частоту и возвращает WAV")
    void synthesizes() {
        TextToSpeechPort.SpeechSynthesisResult result = adapter().synthesize(
                new TextToSpeechPort.SpeechSynthesisRequest("Привет, это Silero", null));

        assertThat(result.audio()).isEqualTo("RIFF-test-wav".getBytes(StandardCharsets.UTF_8));
        assertThat(result.contentType()).isEqualTo("audio/wav");
        assertThat(result.provider()).isEqualTo("silero-http:v4_ru");
        assertThat(result.voice()).isEqualTo("baya");

        String body = lastBody.get();
        assertThat(body).contains("\"text\":\"Привет, это Silero\"");
        assertThat(body).contains("\"voice\":\"baya\"");
        assertThat(body).contains("\"sample_rate\":48000");
    }

    @Test
    @DisplayName("Голос из запроса переопределяет голос по умолчанию")
    void voiceOverride() {
        adapter().synthesize(new TextToSpeechPort.SpeechSynthesisRequest("Текст", "xenia"));

        assertThat(lastBody.get()).contains("\"voice\":\"xenia\"");
    }

    @Test
    @DisplayName("HTTP 500 превращается в retryable MemoryException")
    void serverErrorIsRetryable() {
        nextStatus = 500;
        nextResponse.set("boom".getBytes(StandardCharsets.UTF_8));
        nextContentType = "text/plain";

        assertThatThrownBy(() -> adapter().synthesize(
                new TextToSpeechPort.SpeechSynthesisRequest("Текст", null)))
                .isInstanceOf(MemoryException.class)
                .satisfies(e -> assertThat(((MemoryException) e).retryable()).isTrue())
                .hasMessageContaining("Silero TTS");
    }

    @Test
    @DisplayName("Пустой текст отклоняется без сетевого вызова")
    void emptyTextRejected() {
        assertThatThrownBy(() -> adapter().synthesize(
                new TextToSpeechPort.SpeechSynthesisRequest("   ", null)))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("Пустой текст");
        assertThat(lastBody.get()).isNull();
    }
}
