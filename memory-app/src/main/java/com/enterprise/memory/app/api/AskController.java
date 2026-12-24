package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.AskHistoryResponse;
import com.enterprise.memory.app.api.dto.AskRequest;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.service.AskConversationService;
import com.enterprise.memory.app.service.VoiceAskService;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.LlmPort;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ответы на вопросы сотрудников по корпоративной памяти с цитатами. */
@RestController
@RequestMapping("/api/v1/ask")
public class AskController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AskConversationService conversations;
    private final VoiceAskService voiceAskService;
    private final AuditService audit;

    public AskController(AskConversationService conversations, VoiceAskService voiceAskService, AuditService audit) {
        this.conversations = conversations;
        this.voiceAskService = voiceAskService;
        this.audit = audit;
    }

    @PostMapping
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        return conversations.ask(TenantContext.tenantId(), TenantContext.actor(), request.question(),
                request.topK() == null ? 8 : request.topK(), request.freeStyleEnabled(),
                toChatHistory(request.history()), request.temperature());
    }

    /**
     * Сохранённый контекст выбранного режима: {@code memory} — поиск по памяти,
     * {@code free} — свободный стиль. Ленты режимов независимы.
     */
    @GetMapping("/history")
    public AskHistoryResponse history(@RequestParam(value = "mode", required = false) String mode) {
        return conversations.history(TenantContext.tenantId(), TenantContext.actor(),
                AskConversationService.normalizeMode(mode));
    }

    /** Сбросить контекст только выбранного режима («Новый диалог»). */
    @DeleteMapping("/history")
    public ResponseEntity<Void> clearHistory(@RequestParam(value = "mode", required = false) String mode) {
        conversations.clear(TenantContext.tenantId(), TenantContext.actor(),
                AskConversationService.normalizeMode(mode));
        return ResponseEntity.noContent().build();
    }

    /**
     * Голосовой вопрос: аудио распознаётся Whisper и сразу отправляется в память.
     * Аудио не сохраняется как материал и не загрязняет корпоративную память.
     */
    @PostMapping(value = "/voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AskResponse askVoice(@RequestParam("file") MultipartFile file,
                                @RequestParam(value = "topK", required = false) Integer topK,
                                @RequestParam(value = "freeStyle", required = false) Boolean freeStyle,
                                @RequestParam(value = "language", required = false) String language,
                                @RequestParam(value = "history", required = false) String history,
                                @RequestParam(value = "temperature", required = false) Double temperature) {
        byte[] audio;
        try {
            audio = file == null ? new byte[0] : file.getBytes();
        } catch (IOException e) {
            throw new MemoryException("INGESTION_ERROR", "Не удалось прочитать аудиофайл", e);
        }
        String tenantId = TenantContext.tenantId();
        String actor = TenantContext.actor();
        AskResponse response = voiceAskService.ask(tenantId, actor, audio,
                file == null ? null : file.getOriginalFilename(),
                file == null ? null : file.getContentType(),
                language, topK == null ? 8 : topK, Boolean.TRUE.equals(freeStyle),
                toChatHistory(parseHistory(history)), temperature);
        Map<String, Object> auditDetails = new LinkedHashMap<>();
        auditDetails.put("stt", String.valueOf(response.diagnostics().getOrDefault("stt", "")));
        auditDetails.put("historyMessages", String.valueOf(response.diagnostics().getOrDefault("historyMessages", 0)));
        auditDetails.put("contextMode", String.valueOf(response.diagnostics().getOrDefault("contextMode", "")));
        if (response.diagnostics().get("temperature") != null) {
            auditDetails.put("temperature", String.valueOf(response.diagnostics().get("temperature")));
        }
        audit.record("ASK_VOICE", "ask", null, "SUCCESS", auditDetails);
        return response;
    }

    private static List<LlmPort.ChatMessage> toChatHistory(List<AskRequest.HistoryMessage> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        return history.stream()
                .map(message -> new LlmPort.ChatMessage(message.role(), message.content()))
                .toList();
    }

    private static List<AskRequest.HistoryMessage> parseHistory(String history) {
        if (history == null || history.isBlank()) {
            return List.of();
        }
        try {
            List<AskRequest.HistoryMessage> parsed = MAPPER.readValue(history,
                    new TypeReference<List<AskRequest.HistoryMessage>>() { });
            return parsed == null ? List.of() : parsed;
        } catch (IOException e) {
            throw new MemoryException("VALIDATION_FAILED", "Некорректная история диалога", e);
        }
    }
}
