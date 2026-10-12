package com.enterprise.memory.ai.parse;

import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.error.ValidationFailedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiOutputParserIntegrationTest {

    private final JsonSchemaValidator schemaValidator = new JsonSchemaValidator();
    private final AiOutputParser parser = new AiOutputParser(schemaValidator);

    @Test
    @DisplayName("Валидный JSON проходит схему и привязывается к DTO")
    void parsesValidPayload() {
        String json = """
                {
                  "language": "ru",
                  "summary": "Краткое содержание",
                  "entities": [{"name": "ООО «Ромашка»", "kind": "ORGANIZATION", "confidence": 0.9, "quote": "ООО «Ромашка»"}],
                  "facts": [{"subject": "ООО «Ромашка»", "predicate": "сумма", "kind": "AMOUNT", "object": "100 руб", "confidence": 0.8}],
                  "relations": [],
                  "warnings": []
                }
                """;
        ExtractionPayload payload = parser.parse(json, "extraction.schema.json", ExtractionPayload.class);
        assertThat(payload.entities()).hasSize(1);
        assertThat(payload.entities().getFirst().kind()).isEqualTo("ORGANIZATION");
    }

    @Test
    @DisplayName("Нарушение схемы (confidence > 1) отклоняется с перечнем нарушений")
    void rejectsSchemaViolation() {
        String json = """
                {"language":"ru","summary":"s",
                 "entities":[{"name":"X","kind":"ORGANIZATION","confidence":1.7}],
                 "facts":[],"relations":[]}
                """;
        assertThatThrownBy(() -> parser.parse(json, "extraction.schema.json", ExtractionPayload.class))
                .isInstanceOf(ValidationFailedException.class)
                .satisfies(e -> assertThat(((ValidationFailedException) e).violations()).isNotEmpty());
    }

    @Test
    @DisplayName("Неизвестное поле в ответе модели отклоняется (строгая привязка)")
    void rejectsUnknownField() {
        String json = """
                {"language":"ru","summary":"s","entities":[],"facts":[],"relations":[],"unexpected":1}
                """;
        assertThatThrownBy(() -> parser.parse(json, "extraction.schema.json", ExtractionPayload.class))
                .isInstanceOf(ValidationFailedException.class);
    }
}
