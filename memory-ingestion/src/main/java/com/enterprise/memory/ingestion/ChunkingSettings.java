package com.enterprise.memory.ingestion;

/**
 * Настройки source-aware чанкинга. Значения задаются через окружение
 * (CHUNK_TEXT_MAX_CHARS и т.д.), поэтому размер чанков можно менять без пересборки.
 */
public record ChunkingSettings(
        int textMaxChars,
        int textMinChars,
        int textOverlapChars,
        long audioMaxSeconds,
        int audioMaxChars,
        long audioOverlapSeconds) {

    public ChunkingSettings {
        if (textMaxChars < 100) {
            throw new IllegalArgumentException("textMaxChars должна быть >= 100");
        }
        if (textMinChars < 0) {
            throw new IllegalArgumentException("textMinChars должна быть >= 0");
        }
        if (textOverlapChars < 0 || textOverlapChars >= textMaxChars) {
            throw new IllegalArgumentException("textOverlapChars должна быть в диапазоне [0, textMaxChars)");
        }
        if (audioMaxSeconds <= 0) {
            throw new IllegalArgumentException("audioMaxSeconds должна быть > 0");
        }
        if (audioMaxChars < 100) {
            throw new IllegalArgumentException("audioMaxChars должна быть >= 100");
        }
        if (audioOverlapSeconds < 0 || audioOverlapSeconds >= audioMaxSeconds) {
            throw new IllegalArgumentException("audioOverlapSeconds должна быть в диапазоне [0, audioMaxSeconds)");
        }
    }

    public static ChunkingSettings defaults() {
        return new ChunkingSettings(1200, 200, 150, 60, 1200, 5);
    }
}
