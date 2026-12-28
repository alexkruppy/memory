package com.enterprise.memory.ai.validation;

import com.enterprise.memory.ai.deterministic.RuleBasedExtractor;
import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.support.TextSupport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Семантическая проверка вывода LLM на стороне Java. Проверяет ссылочную целостность
 * (связи и факты ссылаются на существующие сущности), допустимость категорий,
 * диапазоны уверенности и то, что цитаты действительно присутствуют в источнике.
 * Некорректные элементы отбрасываются или исправляются — «мусор» от модели не попадает в память.
 */
public class KnowledgeValidator {

    public ValidatedExtraction validate(ExtractionPayload payload, String sourceText) {
        List<String> warnings = new ArrayList<>(payload.warnings());
        List<String> violations = new ArrayList<>();
        String source = sourceText == null ? "" : sourceText;

        Map<String, ExtractedEntity> entitiesByCanonical = new LinkedHashMap<>();
        for (ExtractedEntity entity : payload.entities()) {
            if (entity.name() == null || entity.name().isBlank()) {
                violations.add("Сущность без имени отброшена");
                continue;
            }
            String canonical = TextSupport.canonicalize(entity.name());
            if (!EntityKind.isKnown(entity.kind())) {
                warnings.add("Неизвестная категория сущности '" + entity.kind() + "' для '" + entity.name()
                        + "', использован OTHER");
            }
            double confidence = clamp(entity.confidence(), 0.6);
            String quote = entity.quote();
            if (quote != null && !quote.isBlank() && !TextSupport.containsIgnoreCase(source, quote)) {
                warnings.add("Цитата сущности '" + entity.name() + "' не найдена в источнике и удалена");
                quote = null;
                confidence = confidence * 0.7;
            }
            ExtractedEntity normalized = new ExtractedEntity(
                    entity.name().strip(),
                    EntityKind.fromString(entity.kind()).name(),
                    entity.aliases(),
                    entity.attributes(),
                    confidence,
                    quote);
            entitiesByCanonical.merge(canonical, normalized, KnowledgeValidator::mergeEntities);
        }

        List<ExtractedFact> facts = new ArrayList<>();
        for (ExtractedFact fact : payload.facts()) {
            if (fact.subject() == null || fact.subject().isBlank() || fact.predicate() == null
                    || fact.predicate().isBlank()) {
                violations.add("Факт без subject/predicate отброшен");
                continue;
            }
            String subjectCanonical = TextSupport.canonicalize(fact.subject());
            if (!entitiesByCanonical.containsKey(subjectCanonical)) {
                warnings.add("Для факта не найдена сущность '" + fact.subject() + "', создана неявная OTHER");
                entitiesByCanonical.put(subjectCanonical, new ExtractedEntity(
                        fact.subject().strip(), EntityKind.OTHER.name(), List.of(), Map.of(), 0.4, null));
            }
            double confidence = clamp(fact.confidence(), 0.6);
            String quote = sanitizeQuote(fact.quote(), source, warnings, "факта «" + fact.predicate() + "»");
            if (quote == null) {
                confidence = confidence * 0.7;
            }
            facts.add(new ExtractedFact(
                    fact.subject().strip(),
                    fact.predicate().strip(),
                    FactKind.fromString(fact.kind()).name(),
                    fact.object() == null ? "" : fact.object().strip(),
                    fact.value() == null ? null : fact.value().strip(),
                    confidence,
                    quote));
        }

        List<ExtractedRelation> relations = new ArrayList<>();
        for (ExtractedRelation relation : payload.relations()) {
            if (relation.from() == null || relation.to() == null || relation.from().isBlank()
                    || relation.to().isBlank()) {
                violations.add("Связь без from/to отброшена");
                continue;
            }
            String fromCanonical = TextSupport.canonicalize(relation.from());
            String toCanonical = TextSupport.canonicalize(relation.to());
            if (!entitiesByCanonical.containsKey(fromCanonical)) {
                warnings.add("Для связи не найдена сущность '" + relation.from() + "', создана неявная OTHER");
                entitiesByCanonical.put(fromCanonical, new ExtractedEntity(
                        relation.from().strip(), EntityKind.OTHER.name(), List.of(), Map.of(), 0.4, null));
            }
            if (!entitiesByCanonical.containsKey(toCanonical)) {
                warnings.add("Для связи не найдена сущность '" + relation.to() + "', создана неявная OTHER");
                entitiesByCanonical.put(toCanonical, new ExtractedEntity(
                        relation.to().strip(), EntityKind.OTHER.name(), List.of(), Map.of(), 0.4, null));
            }
            double confidence = clamp(relation.confidence(), 0.6);
            String quote = sanitizeQuote(relation.quote(), source, warnings, "связи");
            relations.add(new ExtractedRelation(
                    relation.from().strip(),
                    relation.to().strip(),
                    RelationKind.fromString(relation.kind()).name(),
                    quote == null ? confidence * 0.7 : confidence,
                    quote));
        }

        // GigaChat may return only entities for ordinary text despite the prompt.
        // Build deterministic RELATED_TO links from entities mentioned in the same sentence,
        // so the knowledge graph is not left with isolated nodes.
        synthesizeMissingRelations(entitiesByCanonical.values(), relations, source);

        ExtractionPayload sanitized = new ExtractionPayload(
                payload.language() == null || payload.language().isBlank() ? "und" : payload.language(),
                payload.summary() == null ? "" : payload.summary().strip(),
                new ArrayList<>(entitiesByCanonical.values()),
                facts,
                relations,
                List.copyOf(warnings));
        return new ValidatedExtraction(sanitized, warnings, violations);
    }

    private static void synthesizeMissingRelations(Iterable<ExtractedEntity> entities,
                                                   List<ExtractedRelation> relations, String source) {
        if (source == null || source.isBlank()) {
            return;
        }
        List<ExtractedEntity> entityList = new ArrayList<>();
        for (ExtractedEntity entity : entities) {
            if (entity != null && entity.name() != null && !entity.name().isBlank()) {
                entityList.add(entity);
            }
        }
        if (entityList.size() < 2) {
            return;
        }
        Set<String> connectedPairs = new HashSet<>();
        for (ExtractedRelation relation : relations) {
            String from = TextSupport.canonicalize(relation.from());
            String to = TextSupport.canonicalize(relation.to());
            connectedPairs.add(pairKey(from, to));
            connectedPairs.add(pairKey(to, from));
        }
        for (RuleBasedExtractor.Sentence sentence : RuleBasedExtractor.sentences(source)) {
            List<MentionedEntity> mentioned = new ArrayList<>();
            for (ExtractedEntity entity : entityList) {
                int position = mentionPosition(sentence.text(), entity);
                if (position >= 0) {
                    mentioned.add(new MentionedEntity(entity, position));
                }
            }
            mentioned.sort(Comparator.comparingInt(MentionedEntity::position));
            for (int i = 0; i + 1 < mentioned.size(); i++) {
                ExtractedEntity from = mentioned.get(i).entity();
                ExtractedEntity to = mentioned.get(i + 1).entity();
                String fromCanonical = TextSupport.canonicalize(from.name());
                String toCanonical = TextSupport.canonicalize(to.name());
                if (fromCanonical.equals(toCanonical) || connectedPairs.contains(pairKey(fromCanonical, toCanonical))) {
                    continue;
                }
                relations.add(new ExtractedRelation(from.name(), to.name(), RelationKind.RELATED_TO.name(),
                        0.55, sentence.text()));
                connectedPairs.add(pairKey(fromCanonical, toCanonical));
                connectedPairs.add(pairKey(toCanonical, fromCanonical));
            }
        }
    }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final List<String> RU_ENDINGS = List.of(
            "иями", "ями", "ами", "ыми", "ими", "ого", "его", "ому", "ему",
            "ых", "их", "ую", "юю", "ая", "яя", "ое", "ее", "ые", "ие",
            "ой", "ей", "ий", "ый", "ов", "ев", "ям", "ам", "ах", "ях",
            "ом", "ем", "ум", "юм", "ия", "ию", "ие", "ии", "ы", "и",
            "а", "я", "у", "ю", "е", "о", "ь");

    private static int mentionPosition(String sentence, ExtractedEntity entity) {
        int position = directMention(sentence, entity.name());
        if (position >= 0) {
            return position;
        }
        if (entity.aliases() != null) {
            for (String alias : entity.aliases()) {
                position = directMention(sentence, alias);
                if (position >= 0) {
                    return position;
                }
            }
        }
        position = stemMention(sentence, entity.name());
        if (position >= 0) {
            return position;
        }
        if (entity.aliases() != null) {
            for (String alias : entity.aliases()) {
                position = stemMention(sentence, alias);
                if (position >= 0) {
                    return position;
                }
            }
        }
        return -1;
    }

    private static int directMention(String sentence, String phrase) {
        if (phrase == null || phrase.isBlank() || !TextSupport.containsIgnoreCase(sentence, phrase)) {
            return -1;
        }
        return indexOfIgnoreCase(sentence, phrase);
    }

    private static int stemMention(String sentence, String phrase) {
        if (phrase == null || phrase.isBlank()) {
            return -1;
        }
        List<Token> phraseWords = tokens(phrase);
        if (phraseWords.isEmpty()) {
            return -1;
        }
        List<Token> sentenceWords = tokens(sentence);
        if (phraseWords.size() == 1) {
            String stem = stemRu(phraseWords.get(0).text());
            if (stem.length() < 3) {
                return -1;
            }
            for (Token token : sentenceWords) {
                if (stemRu(token.text()).equals(stem)) {
                    return token.start();
                }
            }
            return -1;
        }
        for (int i = 0; i + phraseWords.size() <= sentenceWords.size(); i++) {
            boolean matches = true;
            for (int j = 0; j < phraseWords.size(); j++) {
                String sentenceStem = stemRu(sentenceWords.get(i + j).text());
                if (sentenceStem.length() < 3 || !sentenceStem.equals(stemRu(phraseWords.get(j).text()))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return sentenceWords.get(i).start();
            }
        }
        return -1;
    }

    private static List<Token> tokens(String text) {
        List<Token> result = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            result.add(new Token(matcher.group(), matcher.start()));
        }
        return result;
    }

    private static String stemRu(String word) {
        String value = TextSupport.canonicalize(word).replace('ё', 'е');
        for (String ending : RU_ENDINGS) {
            if (value.endsWith(ending) && value.length() - ending.length() >= 3) {
                return value.substring(0, value.length() - ending.length());
            }
        }
        return value;
    }

    private static int indexOfIgnoreCase(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) {
            return -1;
        }
        return haystack.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
    }

    private static String pairKey(String from, String to) {
        return from + "|" + to;
    }

    private record MentionedEntity(ExtractedEntity entity, int position) {
    }

    private record Token(String text, int start) {
    }

    private static String sanitizeQuote(String quote, String source, List<String> warnings, String label) {
        if (quote == null || quote.isBlank()) {
            return null;
        }
        if (!TextSupport.containsIgnoreCase(source, quote)) {
            warnings.add("Цитата " + label + " не найдена в источнике и удалена");
            return null;
        }
        return quote.strip();
    }

    private static double clamp(Double value, double fallback) {
        if (value == null) {
            return fallback;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static ExtractedEntity mergeEntities(ExtractedEntity a, ExtractedEntity b) {
        List<String> aliases = new ArrayList<>(a.aliases());
        if (!TextSupport.canonicalize(a.name()).equals(TextSupport.canonicalize(b.name()))
                && !aliases.contains(b.name())) {
            aliases.add(b.name());
        }
        aliases.addAll(b.aliases());
        Map<String, String> attributes = new LinkedHashMap<>(a.attributes());
        attributes.putAll(b.attributes());
        double confidence = Math.max(nvl(a.confidence()), nvl(b.confidence()));
        return new ExtractedEntity(a.name(), a.kind(), aliases.stream().distinct().toList(),
                attributes, confidence, a.quote() != null ? a.quote() : b.quote());
    }

    private static double nvl(Double value) {
        return value == null ? 0.0 : value;
    }

    /** Результат семантической проверки. */
    public record ValidatedExtraction(
            ExtractionPayload payload,
            List<String> warnings,
            List<String> violations) {

        public ValidatedExtraction {
            warnings = List.copyOf(warnings);
            violations = List.copyOf(violations);
        }

        public boolean hasWarnings() {
            return !warnings.isEmpty();
        }

        public int entityCount() {
            return payload.entities().size();
        }

        public int factCount() {
            return payload.facts().size();
        }

        public int relationCount() {
            return payload.relations().size();
        }

        public Map<String, Object> summary() {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("language", payload.language());
            summary.put("entities", entityCount());
            summary.put("facts", factCount());
            summary.put("relations", relationCount());
            summary.put("warnings", warnings.size());
            summary.put("violations", violations.size());
            return summary;
        }

        public String summaryText() {
            return payload.summary();
        }

        public String normalizedLanguage() {
            return payload.language() == null ? "und" : payload.language().toLowerCase(Locale.ROOT);
        }
    }
}
