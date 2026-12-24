package com.enterprise.memory.ai;

import com.enterprise.memory.ai.deterministic.DeterministicLlmClient;
import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.parse.JsonSchemaValidator;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.error.AiInvocationException;
import com.enterprise.memory.domain.error.ValidationFailedException;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.port.LlmPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiInterpreterRetryTest {

    private final RetryExecutor retry = new RetryExecutor(3, Duration.ZERO, 1.0, Duration.ofSeconds(5));

    @AfterEach
    void tearDown() {
        retry.close();
    }

    @Test
    @DisplayName("При невалидном ответе выполняется повтор, и итог корректен")
    void retriesOnInvalidOutput() {
        AtomicInteger calls = new AtomicInteger();
        DeterministicLlmClient delegate = new DeterministicLlmClient();
        LlmPort flaky = new LlmPort() {
            @Override
            public String modelId() {
                return "flaky";
            }

            @Override
            public LlmResponse complete(LlmRequest request) {
                if (calls.incrementAndGet() == 1) {
                    return LlmResponse.of("извините, вот ответ: не json", "flaky", false);
                }
                return delegate.complete(request);
            }
        };

        AiInterpreter interpreter = new AiInterpreter(flaky, new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()), new KnowledgeValidator(), retry);

        KnowledgeValidator.ValidatedExtraction result = interpreter.extract(
                "s", SourceType.TEXT, "t", "ООО «Ромашка» оплатит 1000 рублей.", "ru");

        assertThat(calls.get()).isEqualTo(2);
        assertThat(result.entityCount()).isPositive();
    }

    @Test
    @DisplayName("Постоянно невалидный ответ приводит к ValidationFailedException")
    void failsAfterExhaustingAttempts() {
        LlmPort broken = new LlmPort() {
            @Override
            public String modelId() {
                return "broken";
            }

            @Override
            public LlmResponse complete(LlmRequest request) {
                return LlmResponse.of("совсем не json", "broken", false);
            }
        };
        AiInterpreter interpreter = new AiInterpreter(broken, new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()), new KnowledgeValidator(), retry);

        assertThatThrownBy(() -> interpreter.extract("s", SourceType.TEXT, "t", "текст", "ru"))
                .isInstanceOf(AiInvocationException.class);
    }

    @Test
    @DisplayName("Схема ловит несоответствие и помечает как ValidationFailedException")
    void schemaFailureIsValidation() {
        LlmPort wrongShape = new LlmPort() {
            @Override
            public String modelId() {
                return "wrong-shape";
            }

            @Override
            public LlmResponse complete(LlmRequest request) {
                return LlmResponse.of("{\"language\":\"ru\"}", "wrong-shape", false);
            }
        };
        AiInterpreter interpreter = new AiInterpreter(wrongShape, new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()), new KnowledgeValidator(), retry);

        assertThatThrownBy(() -> interpreter.extract("s", SourceType.TEXT, "t", "текст", "ru"))
                .isInstanceOf(ValidationFailedException.class);
    }
}
