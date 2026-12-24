package com.enterprise.memory.domain.model;

/**
 * Доказательство, связывающее извлечённое знание с исходным текстом.
 * Обязательно для трассируемости: любое знание и черновик договора ссылаются на источник.
 */
public record Evidence(
        String sourceId,
        String contentId,
        String locator,
        String quote,
        Integer charStart,
        Integer charEnd,
        double confidence) {

    public Evidence {
        if (confidence < 0.0 || confidence > 1.0) {
            throw new IllegalArgumentException("confidence должен быть в диапазоне [0,1]: " + confidence);
        }
        quote = quote == null ? "" : quote.strip();
    }

    public static Evidence of(String sourceId, String contentId, String quote, double confidence) {
        return new Evidence(sourceId, contentId, null, quote, null, null, confidence);
    }
}
