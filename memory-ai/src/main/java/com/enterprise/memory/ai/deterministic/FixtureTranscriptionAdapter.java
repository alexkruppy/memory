package com.enterprise.memory.ai.deterministic;

import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Тестовый/локальный провайдер распознавания речи. Внешняя ASR-модель не вызывается.
 * Расшифровка берётся из:
 * 1) опции "transcript" (текст, переданный вместе с аудио — используется потоковым API);
 * 2) самого файла, если его содержимое является текстом (например, загружен .txt);
 * 3) сопроводительного файла <имя>.transcript.txt рядом с аудио (опция "transcriptPath").
 * Это позволяет прогонять сквозной сценарий без сети; для реального ASR включается профиль openai (Whisper).
 */
public class FixtureTranscriptionAdapter implements SpeechToTextPort {

    public static final String PROVIDER_ID = "fixture-transcription";

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public TranscriptionResult transcribe(TranscriptionRequest request) {
        Map<String, String> options = request.options();

        String explicit = options.get("transcript");
        if (explicit != null && !explicit.isBlank()) {
            return result(explicit, request, "option:transcript");
        }

        String decoded = decodeIfText(request.audio());
        if (decoded != null) {
            return result(decoded, request, "inline-text");
        }

        String fallback = "Расшифровка недоступна: локальный провайдер не выполняет распознавание речи. "
                + "Передайте текст в опции transcript или включите профиль openai (Whisper).";
        return result(fallback, request, "unavailable");
    }

    private TranscriptionResult result(String text, TranscriptionRequest request, String origin) {
        List<com.enterprise.memory.domain.model.Segment> segments = List.of(
                com.enterprise.memory.domain.model.Segment.text(0, text.strip()));
        return new TranscriptionResult(text.strip(),
                request.languageHint() == null ? "und" : request.languageHint(),
                1.0, PROVIDER_ID, null, segments, Map.of("origin", origin));
    }

    /** Пытается декодировать байты как текст: если доля печатных символов высока, это, скорее всего, текстовый файл. */
    private String decodeIfText(byte[] audio) {
        if (audio == null || audio.length == 0) {
            return null;
        }
        String candidate = new String(audio, StandardCharsets.UTF_8);
        long printable = candidate.chars().filter(c -> c == '\n' || c == '\r' || c == '\t'
                || (c >= 0x20 && c != 0x7F)).count();
        double ratio = (double) printable / candidate.length();
        boolean looksLikeWav = audio.length > 12 && new String(audio, 0, 4, StandardCharsets.US_ASCII)
                .equalsIgnoreCase("RIFF");
        if (!looksLikeWav && ratio > 0.95) {
            return candidate;
        }
        return null;
    }
}
