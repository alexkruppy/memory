package com.enterprise.memory.app.ws;

import com.enterprise.memory.app.api.dto.VoiceTranscription;
import com.enterprise.memory.app.service.VoiceService;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Голосовой WebSocket-канал {@code /ws/voice}.
 *
 * <p><b>Текстовые сообщения</b> (JSON):</p>
 * <ul>
 *   <li>{@code {"action":"ping"}} → {@code {"type":"pong"}}</li>
 *   <li>{@code {"action":"transcribe","text":"..."}} — расшифровка (в fixture-режиме
 *       текст приходит с клиента, в openai-режиме сюда передаются аудио-чанки потоком)</li>
 *   <li>{@code {"action":"contract","text":"...","request":{...ContractDraftRequest}}} —
 *       связка «голос → черновик» через сквозной конвейер</li>
 * </ul>
 *
 * <p><b>Бинарные сообщения</b>: байты аудио. В fixture-режиме декодируются как текст
 * и трактуются как расшифровка; в реальном провайдере каждый фрейм передаётся в STT.</p>
 */
@Component
public class VoiceWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(VoiceWebSocketHandler.class);

    private final VoiceService voice;
    private final SpeechToTextPort stt;
    private final ObjectMapper mapper;

    public VoiceWebSocketHandler(VoiceService voice, SpeechToTextPort stt, ObjectMapper mapper) {
        this.voice = voice;
        this.stt = stt;
        this.mapper = mapper;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        Map<String, Object> payload = parse(message.getPayload());
        String action = payload.get("action") == null ? "" : String.valueOf(payload.get("action"));
        switch (action) {
            case "ping" -> send(session, Map.of("type", "pong"));
            case "transcribe" -> handleTranscribe(session, payload);
            case "contract" -> handleContract(session, payload);
            default -> send(session, Map.of("type", "error",
                    "message", "Неизвестное действие: " + action
                            + ". Поддерживаются: ping, transcribe, contract"));
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        try {
            // Поток аудио. В fixture-режиме пытаемся интерпретировать байты как текст.
            try {
                String text = new String(message.getPayload().array(), StandardCharsets.UTF_8);
                if (!text.isBlank()) {
                    handleTranscribe(session, Map.of("action", "transcribe", "text", text));
                    return;
                }
            } catch (Exception ignored) {
                // байты не являются текстом — пробуем реальный STT
            }
            try {
                VoiceTranscription transcription = voice.transcribe(tenantOf(session), null,
                        message.getPayload().array(), "stream.webm", "audio/webm", "ru", Map.of());
                send(session, Map.of("type", "transcription", "text", transcription.text(),
                        "model", transcription.model(), "contentId", transcription.contentId()));
            } catch (Exception ex) {
                log.warn("Не удалось распознать бинарный кадр: {}", ex.getMessage());
                send(session, Map.of("type", "error",
                        "message", "Бинарные аудио-кадры требуют memory.ai.stt.provider=spring-ai "
                                + "или текстового протокола (action=transcribe)"));
            }
        } catch (Exception ex) {
            log.warn("Ошибка обработки бинарного сообщения: {}", ex.getMessage());
        }
    }

    private void handleTranscribe(WebSocketSession session, Map<String, Object> payload) throws Exception {
        Object text = payload.get("text");
        if (text == null || String.valueOf(text).isBlank()) {
            send(session, Map.of("type", "error", "message", "Поле text обязательно для action=transcribe"));
            return;
        }
        VoiceTranscription transcription = voice.transcribe(tenantOf(session), null,
                new byte[0], "voice.webm", "audio/webm", "ru",
                Map.of("transcript", String.valueOf(text)));
        send(session, Map.of("type", "transcription", "text", transcription.text(),
                "model", transcription.model(), "contentId", transcription.contentId(),
                "sttProvider", stt.providerId()));
    }

    private void handleContract(WebSocketSession session, Map<String, Object> payload) throws Exception {
        Object text = payload.get("text");
        if (text == null || String.valueOf(text).isBlank()) {
            send(session, Map.of("type", "error", "message", "Поле text обязательно для action=contract"));
            return;
        }
        ContractDraftRequest request = mapper.convertValue(
                payload.getOrDefault("request", Map.of()), ContractDraftRequest.class);
        PipelineResult result = voice.toContract(tenantOf(session), "voice-" + System.currentTimeMillis(),
                String.valueOf(text), request);
        send(session, Map.of("type", "pipeline",
                "jobId", result.jobId(),
                "status", result.status().name(),
                "contentId", result.contentId(),
                "draft", result.contractDraft(),
                "errors", result.errors(),
                "steps", result.steps()));
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        log.info("Voice WS подключён: tenant={}", tenantOf(session));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        log.warn("Voice WS ошибка транспорта: {}", exception.getMessage());
        if (session.isOpen()) {
            send(session, Map.of("type", "error", "message", exception.getMessage()));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        log.info("Voice WS закрыт: {}", status);
    }

    private String tenantOf(WebSocketSession session) {
        Object tenant = session.getAttributes().get("tenantId");
        return tenant == null ? "unknown" : String.valueOf(tenant);
    }

    private void send(WebSocketSession session, Map<String, Object> envelope) throws Exception {
        if (session.isOpen()) {
            session.sendMessage(new TextMessage(mapper.writeValueAsString(envelope)));
        }
    }

    private Map<String, Object> parse(String json) {
        try {
            Map<String, Object> map = mapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            if (map == null) {
                return Map.of();
            }
            Map<String, Object> result = new LinkedHashMap<>();
            // список значений нормализуется для сериализации
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                if (entry.getValue() instanceof List<?> list) {
                    result.put(entry.getKey(), list);
                } else {
                    result.put(entry.getKey(), entry.getValue());
                }
            }
            return result;
        } catch (Exception e) {
            return Map.of("action", "", "message", "Некорректный JSON: " + e.getMessage());
        }
    }
}