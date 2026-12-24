package com.enterprise.memory.domain.port;

/**
 * Порт синтеза речи. Позволяет подключить локальный Silero TTS или другой
 * серверный движок, не привязывая API и веб-интерфейс к конкретной реализации.
 */
public interface TextToSpeechPort {

    /** Идентификатор провайдера и модели, например {@code silero-http:v4_ru}. */
    String providerId();

    /** Голос по умолчанию. */
    String voice();

    SpeechSynthesisResult synthesize(SpeechSynthesisRequest request);

    record SpeechSynthesisRequest(String text, String voice) {

        public SpeechSynthesisRequest {
            text = text == null ? "" : text.strip();
            voice = voice == null || voice.isBlank() ? null : voice.strip();
        }
    }

    record SpeechSynthesisResult(byte[] audio, String contentType, String voice, String provider) {

        public SpeechSynthesisResult {
            audio = audio == null ? new byte[0] : audio;
            contentType = contentType == null || contentType.isBlank() ? "audio/wav" : contentType;
            voice = voice == null ? "" : voice;
            provider = provider == null ? "" : provider;
        }
    }
}
