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
    @DisplayName("Для обычного текста без связей LLM строится цепочка RELATED_TO")
    void synthesizesRelationsForOrdinaryText() {
        String text = "В средней полосе России живут такие животные, как лоси, медведи, лисы, волки, зайцы, олени, косули.";
        ExtractionPayload payload = new ExtractionPayload("ru", "Животные средней полосы", List.of(
                new ExtractedEntity("лоси", "PRODUCT", List.of(), Map.of(), 1.0, "лоси"),
                new ExtractedEntity("медведи", "PRODUCT", List.of(), Map.of(), 1.0, "медведи"),
                new ExtractedEntity("лисы", "PRODUCT", List.of(), Map.of(), 1.0, "лисы"),
                new ExtractedEntity("волки", "PRODUCT", List.of(), Map.of(), 1.0, "волки"),
                new ExtractedEntity("зайцы", "PRODUCT", List.of(), Map.of(), 1.0, "зайцы"),
                new ExtractedEntity("олени", "PRODUCT", List.of(), Map.of(), 1.0, "олени"),
                new ExtractedEntity("косули", "PRODUCT", List.of(), Map.of(), 1.0, "косули")),
                List.of(), List.of(), List.of());

        KnowledgeValidator.ValidatedExtraction result = validator.validate(payload, text);

        assertThat(result.payload().relations()).hasSize(6);
        assertThat(result.payload().relations()).allSatisfy(relation -> {
            assertThat(relation.kind()).isEqualTo(RelationKind.RELATED_TO.name());
            assertThat(relation.quote()).isEqualTo(text);
            assertThat(relation.confidence()).isBetween(0.0, 1.0);
            assertThat(relation.from()).isNotEqualTo(relation.to());
        });
        assertThat(result.payload().relations())
                .extracting(ExtractedRelation::from)
                .containsExactly("лоси", "медведи", "лисы", "волки", "зайцы", "олени");
        assertThat(result.payload().relations())
                .extracting(ExtractedRelation::to)
                .containsExactly("медведи", "лисы", "волки", "зайцы", "олени", "косули");
    }

    @Test
    @DisplayName("Связь строится и при падежной форме сущности в исходном тексте")
    void synthesizesRelationForInflectedMention() {
        String text = "волки едят зайцев";
        ExtractionPayload payload = new ExtractionPayload("ru", "", List.of(
                new ExtractedEntity("волки", "PRODUCT", List.of(), Map.of(), 1.0, "волки"),
                new ExtractedEntity("зайцы", "PRODUCT", List.of(), Map.of(), 1.0, "зайцев")),
                List.of(), List.of(), List.of());

        KnowledgeValidator.ValidatedExtraction result = validator.validate(payload, text);

        assertThat(result.payload().relations()).singleElement().satisfies(relation -> {
            assertThat(relation.from()).isEqualTo("волки");
            assertThat(relation.to()).isEqualTo("зайцы");
            assertThat(relation.kind()).isEqualTo(RelationKind.RELATED_TO.name());
            assertThat(relation.quote()).isEqualTo(text);
        });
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
