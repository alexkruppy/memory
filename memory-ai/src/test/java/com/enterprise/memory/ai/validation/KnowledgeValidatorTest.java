package com.enterprise.memory.ai.validation;

import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.RelationKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeValidatorTest {

    private final KnowledgeValidator validator = new KnowledgeValidator();
    private final String source = "ООО «Ромашка» оплатит 100 рублей за услуги.";

    @Test
    @DisplayName("Проверка целостности: неизвестная категория, отсутствующая цитата, неявная сущность")
    void validatesReferencesAndQuotes() {
        ExtractionPayload payload = new ExtractionPayload(
                "ru",
                "summary",
                List.of(
                        new ExtractedEntity("ООО «Ромашка»", "ORGANIZATION", List.of(), Map.of(), 0.9,
                                "ООО «Ромашка»"),
                        new ExtractedEntity("Компания X", "WIDGET", List.of(), Map.of(), 1.5,
                                "которой нет в источнике")),
                List.of(new ExtractedFact("Неизвестная Сторона", "обязан оплатить", "OBLIGATION",
                        "услуги", null, 0.7, null)),
                List.of(
                        new ExtractedRelation("ООО «Ромашка»", "Компания X", "PARTY_TO", 0.8, null),
                        new ExtractedRelation("Призрак", "ООО «Ромашка»", "PARTY_TO", 0.8, null)),
                List.of());

        KnowledgeValidator.ValidatedExtraction result = validator.validate(payload, source);

        assertThat(result.payload().entities())
                .anySatisfy(e -> assertThat(e.name()).isEqualTo("Неизвестная Сторона"))
                .anySatisfy(e -> assertThat(e.name()).isEqualTo("Призрак"))
                .anySatisfy(e -> {
                    if (e.name().equals("Компания X")) {
                        assertThat(e.kind()).isEqualTo(EntityKind.OTHER.name());
                        assertThat(e.confidence()).isLessThanOrEqualTo(1.0);
                        assertThat(e.quote()).isNull();
                    }
                });
        assertThat(result.payload().facts()).hasSize(1);
        assertThat(result.payload().facts().getFirst().kind()).isEqualTo(FactKind.OBLIGATION.name());
        assertThat(result.payload().relations()).hasSize(2);
        assertThat(result.warnings()).anyMatch(w -> w.contains("Для связи не найдена сущность"));
        assertThat(result.warnings()).isNotEmpty();
    }

    @Test
    @DisplayName("Сущность без имени отбрасывается и фиксируется как нарушение")
    void rejectsNamelessEntity() {
        ExtractionPayload payload = new ExtractionPayload("ru", "", List.of(
                new ExtractedEntity("  ", "PERSON", List.of(), Map.of(), 0.5, null)), List.of(), List.of(),
                List.of());
        KnowledgeValidator.ValidatedExtraction result = validator.validate(payload, source);
        assertThat(result.payload().entities()).isEmpty();
        assertThat(result.violations()).anyMatch(v -> v.contains("без имени"));
    }

    @Test
    @DisplayName("Категории приводятся к допустимым значениям, связи — к RelationKind")
    void normalizesKinds() {
        ExtractionPayload payload = new ExtractionPayload("ru", "", List.of(
                new ExtractedEntity("ООО «Ромашка»", "company", List.of(), Map.of(), 0.9, "ООО «Ромашка»"),
                new ExtractedEntity("Иван", "фио", List.of(), Map.of(), 0.9, null)),
                List.of(), List.of(
                new ExtractedRelation("ООО «Ромашка»", "Иван", "представляет", 0.7, null)), List.of());
        KnowledgeValidator.ValidatedExtraction result = validator.validate(payload, source);
        assertThat(result.payload().entities())
                .extracting(ExtractedEntity::kind)
                .contains(EntityKind.ORGANIZATION.name(), EntityKind.PERSON.name());
        assertThat(result.payload().relations().getFirst().kind()).isEqualTo(RelationKind.REPRESENTS.name());
    }

    @Test
    @DisplayName("Валидатор не придумывает связи из совместного упоминания сущностей")
    void doesNotInventCooccurrenceRelations() {
        String text = "В средней полосе обитают волки, зайцы и медведи.";
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("волки", "OTHER", List.of(), Map.of(), 0.9, "волки"),
                new ExtractedEntity("зайцы", "OTHER", List.of(), Map.of(), 0.9, "зайцы"),
                new ExtractedEntity("медведи", "OTHER", List.of(), Map.of(), 0.9, "медведи")),
                List.of(), List.of(), List.of());

        KnowledgeValidator.ValidatedExtraction result = validator.validate(payload, text);

        assertThat(result.payload().relations()).isEmpty();
    }

    @Test
    @DisplayName("Сводка содержит количество извлечённых элементов")
    void summaryCounts() {
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("A", "ORG", List.of(), Map.of(), 0.9, "A")), List.of(), List.of(),
                List.of());
        assertThat(validator.validate(payload, "A").summary())
                .containsEntry("entities", 1)
                .containsEntry("facts", 0);
    }
}
