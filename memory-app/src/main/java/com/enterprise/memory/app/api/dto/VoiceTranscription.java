package com.enterprise.memory.app.api.dto;

/** Результат распознавания речи. */
public record VoiceTranscription(String text, String model, String contentId) {
}