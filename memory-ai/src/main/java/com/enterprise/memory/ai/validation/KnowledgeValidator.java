package com.enterprise.memory.ai.validation;

import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.support.TextSupport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

        ExtractionPayload sanitized = new ExtractionPayload(
                payload.language() == null || payload.language().isBlank() ? "und" : payload.language(),
                payload.summary() == null ? "" : payload.summary().strip(),
                new ArrayList<>(entitiesByCanonical.values()),
                facts,
                relations,
                List.copyOf(warnings));
        return new ValidatedExtraction(sanitized, warnings, violations);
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
