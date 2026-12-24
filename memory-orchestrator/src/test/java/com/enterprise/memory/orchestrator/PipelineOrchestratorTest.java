package com.enterprise.memory.orchestrator;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.ai.deterministic.DeterministicEmbeddingAdapter;
import com.enterprise.memory.ai.deterministic.DeterministicLlmClient;
import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.parse.JsonSchemaValidator;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.contract.ContractAgent;
import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.orchestration.JobStatus;
import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.domain.orchestration.StepType;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.ingestion.DocumentTextExtractor;
import com.enterprise.memory.ingestion.IngestionService;
import com.enterprise.memory.knowledge.KnowledgeService;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import com.enterprise.memory.store.inmemory.InMemoryContentRepository;
import com.enterprise.memory.store.inmemory.InMemoryDraftRepository;
import com.enterprise.memory.store.inmemory.InMemoryGraph;
import com.enterprise.memory.store.inmemory.InMemoryKnowledgeRepository;
import com.enterprise.memory.store.inmemory.InMemoryVectorIndex;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PipelineOrchestratorTest {

    private static final String CONTRACT = """
            Договор № 45-2024 между ООО «Ромашка» и ООО «Вектор».
            ООО «Ромашка», в лице генерального директора Иванова Ивана Петровича, обязуется оплатить
            150 000 рублей не позднее 30.06.2024.
            Иванов Иван Петрович действует на основании Устава.
            Срок оказания услуг — 30 календарных дней с даты подписания.
            """;

    private RetryExecutor retry;
    private InMemoryKnowledgeRepository knowledge;
    private InMemoryGraph graph;
    private InMemoryVectorIndex vectors;
    private InMemoryContentRepository contents;
    private InMemoryDraftRepository drafts;
    private PipelineOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        retry = new RetryExecutor(2, Duration.ZERO, 1.0, Duration.ofSeconds(5));
        knowledge = new InMemoryKnowledgeRepository();
        graph = new InMemoryGraph();
        vectors = new InMemoryVectorIndex();
        contents = new InMemoryContentRepository();
        drafts = new InMemoryDraftRepository();
        var embedder = new DeterministicEmbeddingAdapter(64);
        AiInterpreter interpreter = new AiInterpreter(
                new DeterministicLlmClient(), new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()), new KnowledgeValidator(), retry);
        KnowledgeService knowledgeService = new KnowledgeService(interpreter, knowledge, graph, vectors, embedder);
        IngestionService ingestion = new IngestionService(new StubStt(), new DocumentTextExtractor());
        HybridRetrievalService retrieval = new HybridRetrievalService(embedder, vectors, contents, knowledge, graph);
        ContractAgent contractAgent = new ContractAgent(new DeterministicLlmClient(), new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()), retry, knowledge, drafts);
        orchestrator = new PipelineOrchestrator(new JobPlanner(), ingestion, knowledgeService, contents,
                retrieval, contractAgent);
    }

    @AfterEach
    void tearDown() {
        retry.close();
    }

    @Test
    @DisplayName("Сквозной сценарий: контент принят, знания сохранены, черновик собран с цитатами")
    void endToEndPipelineCompletes() {
        PipelineRequest request = new PipelineRequest("t1", "src-1", SourceType.TEXT, "Договор поставки",
                CONTRACT, Map.of(),
                new ContractDraftRequest("Договор поставки № 45", "поставка", "ООО «Вектор»",
                        "Подготовить проект к подписанию", List.of(), 10), true, true);

        PipelineResult result = orchestrator.run(request);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.errors()).isEmpty();
        assertThat(result.steps()).extracting(s -> s.step().type())
                .containsExactly(StepType.INGEST, StepType.INTERPRET, StepType.PERSIST, StepType.INDEX,
                        StepType.RETRIEVE, StepType.DRAFT);
        assertThat(result.steps()).allSatisfy(s -> assertThat(s.status()).isEqualTo(JobStatus.COMPLETED));
        assertThat(result.contentId()).isEqualTo(IngestionService.contentId("t1", "src-1"));

        assertThat(result.extractionSummary().get("persistedFacts")).isInstanceOf(Integer.class);
        assertThat(contents.count("t1")).isEqualTo(1);
        assertThat(knowledge.countEntities("t1")).isGreaterThanOrEqualTo(4);
        assertThat(knowledge.findAllFacts("t1", 100)).isNotEmpty();

        assertThat(result.retrieval()).isNotNull();
        assertThat(result.retrieval().items()).anyMatch(i -> i.itemType() == RetrievalItemType.FACT);

        ContractDraft draft = result.contractDraft();
        assertThat(draft).isNotNull();
        assertThat(draft.sections()).extracting(ContractDraft.ContractSection::heading)
                .contains("Цена и порядок расчётов");
        ContractDraft.ContractSection price = draft.sections().stream()
                .filter(s -> s.heading().contains("Цена")).findFirst().orElseThrow();
        assertThat(price.body()).contains("150 000");
        assertThat(price.citations()).anyMatch(c -> c.sourceId().equals("src-1") && c.quote() != null);
        assertThat(draft.sources()).anyMatch(s -> s.sourceId().equals("src-1"));
        assertThat(drafts.findAll("t1", 10)).hasSize(1);
    }

    @Test
    @DisplayName("Работа без договора: принять и запомнить, без поиска и черновика")
    void pipelineWithoutContract() {
        PipelineRequest request = PipelineRequest.text("t1", "src-2", "Заметка",
                "Совещание: согласовали бюджет 150 000 рублей.");

        PipelineResult result = orchestrator.run(request);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.steps()).extracting(s -> s.step().type())
                .doesNotContain(StepType.RETRIEVE, StepType.DRAFT);
        assertThat(result.contractDraft()).isNull();
        assertThat(result.extractionSummary()).isEmpty();
        assertThat(contents.count("t1")).isEqualTo(1);
    }

    @Test
    @DisplayName("persist=false не сохраняет контент в хранилище, остальные шаги выполняются")
    void persistDisabledSkipsContentSave() {
        PipelineRequest request = new PipelineRequest("t1", "src-3", SourceType.TEXT, "Договор поставки",
                CONTRACT, Map.of(), null, true, false);

        PipelineResult result = orchestrator.run(request);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(contents.count("t1")).isZero();
        assertThat(knowledge.countFacts("t1")).isPositive();
    }

    private static final class StubStt implements SpeechToTextPort {
        @Override
        public String providerId() {
            return "stub-stt";
        }

        @Override
        public TranscriptionResult transcribe(TranscriptionRequest request) {
            String text = request.options().getOrDefault("transcript", "stub transcript");
            return TranscriptionResult.plain(text, providerId());
        }
    }
}