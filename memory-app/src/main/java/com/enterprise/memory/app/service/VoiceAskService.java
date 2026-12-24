package com.enterprise.memory.app.service;

import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Голосовой вопрос к памяти: распознаёт короткую запись через STT и передаёт
 * текст в {@link AskConversationService}. В отличие от голосового канала загрузки,
 * запись вопроса не сохраняется как материал корпоративной памяти.
 */
@Service
public class VoiceAskService {

    private final SpeechToTextPort stt;
    private final AskConversationService conversations;

    public VoiceAskService(SpeechToTextPort stt, AskConversationService conversations) {
        this.stt = stt;
        this.conversations = conversations;
    }

    public AskResponse ask(String tenantId, String actor, byte[] audio, String filename, String contentType,
                           String language, int topK, boolean freeStyle,
                           List<LlmPort.ChatMessage> history) {
        return ask(tenantId, actor, audio, filename, contentType, language, topK, freeStyle, history, null);
    }

    public AskResponse ask(String tenantId, String actor, byte[] audio, String filename, String contentType,
                           String language, int topK, boolean freeStyle,
                           List<LlmPort.ChatMessage> history, Double temperature) {
        if (audio == null || audio.length == 0) {
            throw new MemoryException("VALIDATION_FAILED", "Аудио не передано или пусто");
        }
        String languageHint = language == null || language.isBlank() ? "ru" : language.strip();
        TranscriptionResult transcription = stt.transcribe(new SpeechToTextPort.TranscriptionRequest(
                audio,
                filename == null || filename.isBlank() ? "question.webm" : filename,
                contentType == null || contentType.isBlank() ? "audio/webm" : contentType,
                languageHint,
                Map.of()));
        String question = transcription.text() == null ? "" : transcription.text().strip();
        if (question.isBlank()) {
            throw new MemoryException("STT_EMPTY_TRANSCRIPT",
                    "Не удалось распознать речь. Повторите запись или введите вопрос текстом.");
        }
        AskResponse response = conversations.ask(tenantId, actor, question, topK, freeStyle, history,
                temperature);
        Map<String, Object> diagnostics = new LinkedHashMap<>(response.diagnostics());
        diagnostics.put("input", "voice");
        diagnostics.put("stt", transcription.provider());
        return new AskResponse(response.question(), response.answer(), response.model(),
                response.deterministic(), response.citations(), diagnostics);
    }
}
