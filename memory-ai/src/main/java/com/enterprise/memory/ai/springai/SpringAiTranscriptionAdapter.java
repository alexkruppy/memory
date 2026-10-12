package com.enterprise.memory.ai.springai;

import com.enterprise.memory.domain.error.AiInvocationException;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import java.util.Map;

/** Адаптер распознавания речи через Spring AI TranscriptionModel (например, Whisper). */
public class SpringAiTranscriptionAdapter implements SpeechToTextPort {

    private final TranscriptionModel transcriptionModel;
    private final String providerId;

    public SpringAiTranscriptionAdapter(TranscriptionModel transcriptionModel, String providerId) {
        this.transcriptionModel = transcriptionModel;
        this.providerId = providerId;
    }

    @Override
    public String providerId() {
        return providerId;
    }

    @Override
    public TranscriptionResult transcribe(TranscriptionRequest request) {
        try {
            Resource resource = new ByteArrayResource(request.audio()) {
                @Override
                public String getFilename() {
                    return request.filename() == null ? "audio.wav" : request.filename();
                }
            };
            String text = transcriptionModel.transcribe(resource);
            return new TranscriptionResult(text, request.languageHint() == null ? "und" : request.languageHint(),
                    0.9, providerId, null, java.util.List.of(), Map.of());
        } catch (RuntimeException e) {
            throw new AiInvocationException("Ошибка распознавания речи через " + providerId + ": " + e.getMessage(),
                    e, true);
        }
    }
}
