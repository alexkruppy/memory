package com.enterprise.memory.ai;

import com.enterprise.memory.ai.deterministic.DeterministicLlmClient;
import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.parse.JsonSchemaValidator;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.model.SourceType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class AiInterpreterTest {

    private RetryExecutor retry;
    private AiInterpreter interpreter;

    private static final String CONTRACT = """
            Договор № 45-2024 между ООО «Ромашка» и ООО «Вектор».
            ООО «Ромашка», в лице генерального директора Иванова Ивана Петровича, обязуется оплатить
            150 000 рублей не позднее 30.06.2024.
            Иванов Иван Петрович действует на основании Устава.
            Срок оказания услуг — 30 календарных дней с даты подписания.
            """;

    @BeforeEach
    void setUp() {
        retry = new RetryExecutor(2, Duration.ZERO, 1.0, Duration.ofSeconds(5));
        interpreter = new AiInterpreter(
                new DeterministicLlmClient(),
                new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()),
                new KnowledgeValidator(),
                retry);
    }

    @AfterEach
    void tearDown() {
        retry.close();
    }

    @Test
    @DisplayName("Сквозное извлечение детерминированным клиентом проходит схему и проверку Java")
    void extractsKnowledgeEndToEnd() {
        KnowledgeValidator.ValidatedExtraction result = interpreter.extract(
                "src-1", SourceType.DOCUMENT, "Договор 45-2024", CONTRACT, "ru");

        assertThat(result.payload().language()).isEqualTo("ru");
        assertThat(result.entityCount()).isGreaterThanOrEqualTo(4);
        assertThat(result.payload().entities())
                .anySatisfy(e -> {
                    if (e.kind().equals(EntityKind.ORGANIZATION.name())) {
                        assertThat(e.name()).contains("Ромашка");
                    }
                });
        assertThat(result.payload().facts())
                .anySatisfy(f -> {
                    if (f.kind().equals(FactKind.AMOUNT.name())) {
                        assertThat(f.object()).contains("150");
                    }
                });
        assertThat(result.payload().relations())
                .anyMatch(r -> r.kind().equals(RelationKind.PARTY_TO.name()));
    }

    @Test
    @DisplayName("Резюме контента формируется без ошибок")
    void summarizesContent() {
        String summary = interpreter.summarize("Договор", CONTRACT, "ru");
        assertThat(summary).isNotBlank().contains("Договор");
    }

    @Test
    @DisplayName("Детерминированный интерпретатор помечен как deterministic")
    void deterministicFlag() {
        assertThat(interpreter.deterministic()).isTrue();
        assertThat(interpreter.modelId()).isEqualTo(DeterministicLlmClient.MODEL_ID);
    }
}
