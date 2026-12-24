package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.model.TranscriptionResult;

import java.util.Map;

/**
 * Порт распознавания речи. Позволяет подключать Whisper/OpenAI, локальные модели
 * и тестовый провайдер, читающий расшифровку из сопроводительного файла.
 */
public interface SpeechToTextPort {

    String providerId();

    TranscriptionResult transcribe(TranscriptionRequest request);

    record TranscriptionRequest(
            byte[] audio,
            String filename,
            String contentType,
            String languageHint,
            Map<String, String> options) {

        public TranscriptionRequest {
            audio = audio == null ? new byte[0] : audio;
            options = options == null ? Map.of() : Map.copyOf(options);
        }
    }
}
