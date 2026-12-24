package com.enterprise.memory.contract;

import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.parse.JsonSchemaValidator;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.store.inmemory.InMemoryDraftRepository;
import com.enterprise.memory.store.inmemory.InMemoryKnowledgeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ContractAgentTest {

    private InMemoryKnowledgeRepository knowledge;
    private InMemoryDraftRepository drafts;
    private RetryExecutor retry;
    private PromptLibrary prompts;

    @BeforeEach
    void setUp() {
        knowledge = new InMemoryKnowledgeRepository();
        drafts = new InMemoryDraftRepository();
        retry = new RetryExecutor(2, Duration.ZERO, 1.0, Duration.ofSeconds(5));
        prompts = new PromptLibrary();
    }

    private ContractAgent deterministicAgent(LlmPort llm) {
        return new ContractAgent(llm, prompts, new AiOutputParser(new JsonSchemaValidator()),
                retry, knowledge, drafts);
    }

    private void seedFacts() {
        knowledge.saveFacts("t1", List.of(
                fact("f-party", "ООО «Ромашка» и ООО «Вектор» заключили договор", FactKind.PARTY,
                        "ООО «Ромашка», ООО «Вектор»"),
                fact("f-amount", "ООО «Ромашка» обязуется оплатить 150 000 рублей", FactKind.AMOUNT,
                        "150 000 рублей"),
                fact("f-deadline", "оплата не позднее 30.06.2024", FactKind.DEADLINE, "30.06.2024"),
                fact("f-term", "срок оказания услуг — 30 календарных дней", FactKind.TERM,
                        "30 календарных дней")));
    }

    private MemoryFact fact(String id, String predicate, FactKind kind, String object) {
        return new MemoryFact(id, "t1", "e-romashka", "ООО «Ромашка»", predicate, kind, object, null, null,
                null, null, 0.85, "src-1", Instant.now(),
                List.of(Evidence.of("src-1", "c1", "\"" + predicate + "\"", 0.85)));
    }

    private RetrievalResult retrieval(String... factIds) {
        List<RetrievedItem> items = List.of();
        var list = new java.util.ArrayList<RetrievedItem>();
        for (String factId : factIds) {
            list.add(new RetrievedItem(RetrievalItemType.FACT, "fact:" + factId, "t", "text", 0.5,
                    "src-1", "c1", null, null, Map.of("vector", 0.5)));
        }
        return new RetrievalResult("запрос", list, Instant.now(), Map.of());
    }

    @Test
    @DisplayName("Детерминированный черновик: разделы из фактов, цитаты и источники, сохранение")
    void deterministicDraftBuildsSectionsWithCitations() {
        seedFacts();
        ContractAgent agent = deterministicAgent(new com.enterprise.memory.ai.deterministic.DeterministicLlmClient());
        ContractDraftRequest request = new ContractDraftRequest("Договор поставки № 1", "поставка",
                "ООО «Вектор»", "Подготовить проект к подписанию", List.of(), 10);

        ContractDraft draft = agent.draft("t1", request, retrieval("f-party", "f-amount", "f-deadline", "f-term"));

        assertThat(draft.title()).isEqualTo("Договор поставки № 1");
        assertThat(draft.contractType()).isEqualTo("поставка");
        assertThat(draft.parties()).contains("ООО «Вектор»", "ООО «Ромашка»");
        assertThat(draft.model()).isEqualTo(com.enterprise.memory.ai.deterministic.DeterministicLlmClient.MODEL_ID);
        assertThat(draft.status()).isEqualTo("DRAFT");

        ContractDraft.ContractSection price = draft.sections().stream()
                .filter(s -> s.heading().contains("Цена"))
                .findFirst().orElseThrow();
        assertThat(price.body()).contains("150 000");
        assertThat(price.factIds()).contains("f-amount");
        assertThat(price.citations()).anyMatch(c -> c.sourceId().equals("src-1")
                && c.quote().contains("оплатить 150 000"));

        assertThat(draft.sources()).anyMatch(s -> s.sourceId().equals("src-1") && s.contentId().equals("c1"));
        assertThat(drafts.findAll("t1", 10)).hasSize(1);
    }

    @Test
    @DisplayName("LLM-путь: разделы из модели, факты привязываются к цитатам и источникам")
    void llmPathParsesAndEnriches() {
        seedFacts();
        LlmPort llm = new TestExternalLlm();
        ContractAgent agent = deterministicAgent(llm);
        ContractDraftRequest request = new ContractDraftRequest("Договор на оказание услуг", "услуги",
                null, null, List.of(), 10);

        ContractDraft draft = agent.draft("t1", request, retrieval("f-term", "f-amount"));

        assertThat(draft.model()).isEqualTo("test-llm");
        assertThat(draft.sections()).isNotEmpty();
        ContractDraft.ContractSection first = draft.sections().get(0);
        assertThat(first.factIds()).contains("f-amount");
        assertThat(first.body()).contains("150 000 рублей");
        assertThat(first.citations()).anyMatch(c -> c.factId().equals("f-amount")
                && c.sourceId().equals("src-1") && c.quote() != null);
        assertThat(draft.warnings()).isEmpty();
    }

    @Test
    @DisplayName("Без фактов черновик собирается с предупреждением")
    void noFactsProducesWarning() {
        ContractAgent agent = deterministicAgent(new com.enterprise.memory.ai.deterministic.DeterministicLlmClient());
        ContractDraftRequest request = new ContractDraftRequest(null, "поставка", null, null, List.of(), 10);

        ContractDraft draft = agent.draft("t1", request, retrieval());

        assertThat(draft.sections()).isEmpty();
        assertThat(draft.warnings()).anyMatch(w -> w.contains("подтверждённых фактов"));
    }

    @Test
    @DisplayName("Типы договоров сворачиваются в шаблоны разделов")
    void typeKeysMapToTemplates() {
        assertThat(ContractAgent.typeKey("Договор поставки")).isEqualTo("SUPPLY");
        assertThat(ContractAgent.typeKey("supply-agreement")).isEqualTo("SUPPLY");
        assertThat(ContractAgent.typeKey("услуги")).isEqualTo("SERVICE");
        assertThat(ContractAgent.typeKey("аренда")).isEqualTo("GENERAL");
        assertThat(ContractAgent.typeKey(null)).isEqualTo("GENERAL");
    }

    /** Внешний LLM для теста: недетерминированный, отвечает корректным JSON по схеме. */
    private static final class TestExternalLlm implements LlmPort {
        @Override
        public String modelId() {
            return "test-llm";
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            String json = """
                    {
                      "title": "Договор на оказание услуг",
                      "sections": [
                        {
                          "heading": "Цена и порядок расчётов",
                          "body": "Стоимость услуг составляет 150 000 рублей, оплата по факту оказания.",
                          "factIds": ["f-amount"]
                        },
                        {
                          "heading": "Сроки оказания услуг",
                          "body": "Услуги оказываются в течение 30 календарных дней.",
                          "factIds": ["f-term"]
                        }
                      ],
                      "warnings": []
                    }
                    """;
            return LlmResponse.of(json, modelId(), false);
        }
    }
}