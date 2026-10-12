package com.enterprise.memory.domain.support;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Нормализация и сравнение текста, используемые при канонизации сущностей и поиске. */
public final class TextSupport {

    private TextSupport() {
    }

    /** Сворачивает пробелы, убирает управляющие символы и обрезает края. */
    public static String normalizeWhitespace(String input) {
        if (input == null) {
            return "";
        }
        return input.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", " ")
                .replaceAll("[\\t\\x0B\\f\\r]+", " ")
                .replaceAll("[ ]{2,}", " ")
                .replaceAll("(?m)^\\s+|\\s+$", "")
                .strip();
    }

    /** Каноническая форма имени сущности: нижний регистр, без пунктуации и лишних пробелов. */
    public static String canonicalize(String name) {
        if (name == null) {
            return "";
        }
        String s = Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        s = s.replaceAll("[«»\"'`.,;:!?()\\[\\]{}]+", " ");
        s = s.replaceAll("[\\s\\u00a0]+", " ");
        return s.strip();
    }

    public static boolean containsIgnoreCase(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isBlank()) {
            return false;
        }
        return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    /** Простая токенизация: слова и числа длиной не менее двух символов. */
    public static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String token : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}\\d]+")) {
            if (token.length() >= 2) {
                result.add(token);
            }
        }
        return result;
    }

    /** Находит позицию фрагмента в тексте без учёта регистра, либо -1. */
    public static int indexOfIgnoreCase(String text, String fragment) {
        if (text == null || fragment == null || fragment.isBlank()) {
            return -1;
        }
        return text.toLowerCase(Locale.ROOT).indexOf(fragment.toLowerCase(Locale.ROOT));
    }
}
