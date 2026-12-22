package com.enterprise.memory.domain.support;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Нормализация и сравнение текста, используемые при канонизации сущностей и поиске. */
public final class TextSupport {

    private static final Set<String> QUERY_STOP_WORDS = Set.copyOf(List.of(
            "что", "чтобы", "как", "где", "когда", "кто", "какой", "какая", "какое", "какие",
            "каком", "каких", "какую", "каким", "какими", "чей", "чья", "чьё", "чьи",
            "для", "при", "про", "или", "если", "это", "этот", "эта", "эти", "этого", "этой",
            "этом", "этим", "этих", "был", "была", "было", "были", "быть", "есть",
            "по", "на", "не", "ни", "но", "из", "от", "до", "за", "в", "во", "к", "ко", "с",
            "со", "у", "о", "об", "обо", "и", "а", "да", "ли", "же", "бы", "так", "там", "тут",
            "здесь", "ты", "вы", "я", "мы", "он", "она", "оно", "они", "мне", "меня", "тебя",
            "тебе", "нас", "вас", "мой", "моя", "моё", "мои", "твой", "твоя", "твоё", "твои",
            "свой", "своя", "своё", "свои", "знаешь", "знаете", "знает", "знать", "скажи",
            "скажите", "расскажи", "расскажите", "пожалуйста", "можно", "нужно", "надо", "такое",
            "такой", "такая", "такие", "под", "над", "перед", "через", "между", "без", "около",
            "после", "ради", "сквозь", "the", "and", "for", "with", "what", "when", "where",
            "which", "who", "how", "is", "are", "was", "were", "do", "does", "did", "of", "to",
            "in", "on", "at", "a", "an", "about", "tell", "me", "you", "your", "i"));

    private static final List<String> RU_ENDINGS = List.of(
            "иями", "ями", "ами", "ого", "его", "ому", "ему", "ыми", "ими",
            "ская", "ское", "ские", "ской", "скую", "ских", "ться", "ется", "ются",
            "ает", "ают", "яет", "яют", "ить", "ать", "ять", "еть", "уть",
            "ия", "ие", "ии", "ию", "ий", "ой", "ый", "ей", "ом", "ем", "ам", "ям", "ах", "ях",
            "ов", "ев", "ью", "ая", "яя", "ое", "ее", "ые", "ых", "их", "ую", "юю", "им", "ым",
            "а", "я", "о", "е", "у", "ю", "ы", "и", "ь", "й");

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

    /**
     * Термины для текстового поиска: без вопросительных/служебных слов и с грубой
     * нормализацией русских окончаний. Нужна, чтобы «о колбасе» находило «колбасы».
     */
    public static List<String> searchTerms(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> terms = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String token : tokens(text)) {
            if (QUERY_STOP_WORDS.contains(token)) {
                continue;
            }
            String term = stem(token);
            if (term.length() >= 2 && seen.add(term)) {
                terms.add(term);
            }
        }
        return List.copyOf(terms);
    }

    /** Приводит ё к е, чтобы поиск не зависел от варианта записи слова. */
    public static String foldYo(String value) {
        return value == null ? "" : value.replace('ё', 'е').replace('Ё', 'Е');
    }

    /** Проверяет вхождение поискового термина с учётом регистра и ё/е. */
    public static boolean containsSearchTerm(String haystack, String term) {
        if (haystack == null || term == null || term.isBlank()) {
            return false;
        }
        return foldYo(haystack).toLowerCase(Locale.ROOT)
                .contains(foldYo(term).toLowerCase(Locale.ROOT));
    }

    private static String stem(String token) {
        String word = foldYo(token).toLowerCase(Locale.ROOT);
        if (word.length() <= 4 || word.chars().noneMatch(c -> c >= 'а' && c <= 'я')) {
            return word;
        }
        for (String ending : RU_ENDINGS) {
            int remaining = word.length() - ending.length();
            int minimum = ending.length() >= 3 ? 5 : 3;
            if (word.endsWith(ending) && remaining >= minimum) {
                return word.substring(0, remaining);
            }
        }
        return word;
    }

    /** Находит позицию фрагмента в тексте без учёта регистра, либо -1. */
    public static int indexOfIgnoreCase(String text, String fragment) {
        if (text == null || fragment == null || fragment.isBlank()) {
            return -1;
        }
        return text.toLowerCase(Locale.ROOT).indexOf(fragment.toLowerCase(Locale.ROOT));
    }
}
