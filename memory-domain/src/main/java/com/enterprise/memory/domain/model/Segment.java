package com.enterprise.memory.domain.model;

import java.time.Duration;

/**
 * Фрагмент нормализованного контента. Для аудио содержит таймкоды и говорящего,
 * для документов — страницу, для текста — порядковый номер.
 */
public record Segment(
        int index,
        String text,
        Duration start,
        Duration end,
        String speaker,
        Integer page) {

    public static Segment text(int index, String text) {
        return new Segment(index, text, null, null, null, null);
    }

    public static Segment audio(int index, String text, Duration start, Duration end, String speaker) {
        return new Segment(index, text, start, end, speaker, null);
    }

    public static Segment page(int index, String text, int page) {
        return new Segment(index, text, null, null, null, page);
    }

    /** Человекочитаемый локатор для ссылки на источник. */
    public String locator() {
        if (start != null && end != null) {
            return "audio:" + format(start) + "-" + format(end);
        }
        if (page != null) {
            return "page:" + page;
        }
        return "segment:" + index;
    }

    private static String format(Duration d) {
        long totalSeconds = d.getSeconds();
        return "%02d:%02d".formatted(totalSeconds / 60, totalSeconds % 60);
    }
}
