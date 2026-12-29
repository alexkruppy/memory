package com.enterprise.memory.knowledge;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Детерминированно выделяет количественную группу перед существительным:
 * «большинство людей» → «людей», «большая часть охотников» → «охотников».
 * Возвращает только основу без догадок о лемме; сопоставление с каноническим
 * именем выполняет резолвер по стемам или онтологии.
 */
final class QuantifierNormalizer {

    private static final Set<String> PREFIX_TOKENS = Set.of(
            "большинство", "большинства", "большинству", "большинством",
            "часть", "части", "частью",
            "многие", "многих", "некоторые", "некоторых",
            "все", "всех", "вся", "весь",
            "каждый", "каждая", "каждые", "каждого", "каждой",
            "группа", "группы", "группу", "группе", "группой",
            "число", "числа", "множество", "множества",
            "половина", "половины", "треть", "трети", "четверть", "четверти",
            "сотни", "тысячи", "миллионы", "миллионов",
            "из", "изо", "эти", "этих", "наши", "наших"
    );

    /**
     * Частые формы множественного/genitive, которые не выводятся простым
     * отсечением окончания. Применяются только к основе количественной группы
     * или к эвристическому разбору простого предложения.
     */
    private static final Map<String, String> IRREGULAR_CANONICAL = Map.ofEntries(
            Map.entry("людей", "люди"),
            Map.entry("детей", "дети"),
            Map.entry("женщин", "женщины"),
            Map.entry("мужчин", "мужчины"),
            Map.entry("жителей", "жители"),
            Map.entry("граждан", "граждане"),
            Map.entry("учеников", "ученики"),
            Map.entry("студентов", "студенты"),
            Map.entry("работников", "работники"),
            Map.entry("сотрудников", "сотрудники")
    );

    private QuantifierNormalizer() {
    }

    static Optional<String> corePhrase(String phrase) {
        List<String> tokens = LexicalStems.tokens(phrase);
        int prefix = consumePrefix(tokens, 0, tokens.size());
        if (prefix == 0 || prefix >= tokens.size()) {
            return Optional.empty();
        }
        return Optional.of(String.join(" ", tokens.subList(prefix, tokens.size())));
    }

    static String canonicalizeCore(String core) {
        List<String> tokens = LexicalStems.tokens(core);
        if (tokens.isEmpty()) {
            return "";
        }
        if (tokens.size() == 1) {
            String token = tokens.get(0);
            return IRREGULAR_CANONICAL.getOrDefault(token, token);
        }
        return String.join(" ", tokens);
    }

    static String canonicalNoun(String token) {
        String normalized = LexicalStems.normalize(token);
        return IRREGULAR_CANONICAL.getOrDefault(normalized, normalized);
    }

    static boolean isAllPrefix(List<String> tokens) {
        return tokens != null && !tokens.isEmpty()
                && consumePrefix(tokens, 0, tokens.size()) == tokens.size();
    }

    static int consumePrefix(List<String> tokens, int from, int to) {
        int i = from;
        while (i < to) {
            String token = tokens.get(i);
            if (i + 1 < to && isBolshayaPart(token) && "часть".equals(tokens.get(i + 1))) {
                i += 2;
                continue;
            }
            if (PREFIX_TOKENS.contains(token)) {
                i++;
                continue;
            }
            break;
        }
        return i;
    }

    private static boolean isBolshayaPart(String token) {
        return "большая".equals(token) || "большую".equals(token) || "большей".equals(token);
    }
}
