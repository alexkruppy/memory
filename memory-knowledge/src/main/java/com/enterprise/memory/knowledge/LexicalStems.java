package com.enterprise.memory.knowledge;

import com.enterprise.memory.domain.support.TextSupport;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Локальная нормализация токенов и грубое отсечение русских окончаний для
 * детерминированного сопоставления словоформ в резолвере и fallback-извлечении.
 * Не заменяет морфологический анализатор и используется только для точного
 * сопоставления известных имён/терминов, а не для свободного объединения сущностей.
 */
final class LexicalStems {

    private static final Pattern WORD = Pattern.compile(
            "[\\p{L}\\p{N}]+(?:[-'][\\p{L}\\p{N}]+)*", Pattern.UNICODE_CHARACTER_CLASS);

    private static final List<String> RU_ENDINGS = List.of(
            "иями", "ями", "ами", "ыми", "ими", "ого", "его", "ому", "ему",
            "ых", "их", "ую", "юю", "ая", "яя", "ое", "ее", "ые", "ие",
            "ой", "ей", "ий", "ый", "ов", "ев", "ям", "ам", "ах", "ях",
            "ом", "ем", "ум", "юм", "ия", "ию", "ие", "ии", "ы", "и",
            "а", "я", "у", "ю", "е", "о", "ь");

    private LexicalStems() {
    }

    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return TextSupport.foldYo(value).toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .strip();
    }

    /** Токенизация с сохранением однобуквенных слов (предлогов «в», «с», «о»). */
    static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            String token = normalize(matcher.group());
            if (!token.isBlank()) {
                result.add(token);
            }
        }
        return List.copyOf(result);
    }

    static String stem(String token) {
        String value = normalize(token);
        for (String ending : RU_ENDINGS) {
            if (value.endsWith(ending) && value.length() - ending.length() >= 3) {
                return value.substring(0, value.length() - ending.length());
            }
        }
        return value;
    }

    static boolean stemsMatch(String left, String right) {
        String leftStem = stem(left);
        String rightStem = stem(right);
        return leftStem.length() >= 2 && leftStem.equals(rightStem);
    }
}
