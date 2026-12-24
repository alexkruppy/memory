package com.enterprise.memory.domain.model;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Результат распознавания речи. */
public record TranscriptionResult(
        String text,
        String language,
        double confidence,
        String provider,
        Duration duration,
        List<Segment> segments,
        Map<String, String> metadata) {

    public TranscriptionResult {
        text = text == null ? "" : text.strip();
        language = language == null ? "und" : language;
        provider = provider == null ? "unknown" : provider;
        segments = segments == null ? List.of() : List.copyOf(segments);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public static TranscriptionResult plain(String text, String provider) {
        return new TranscriptionResult(text, "und", 1.0, provider, null, List.of(), Map.of());
    }
}
