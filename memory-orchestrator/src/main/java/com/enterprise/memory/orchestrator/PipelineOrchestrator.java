package com.enterprise.memory.orchestrator;

import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.contract.ContractAgent;
import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.orchestration.JobStatus;
import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.domain.orchestration.PlanStep;
import com.enterprise.memory.domain.orchestration.StepOutcome;
import com.enterprise.memory.domain.orchestration.StepType;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.ingestion.IngestionService;
import com.enterprise.memory.knowledge.KnowledgeService;
import com.enterprise.memory.retrieval.HybridRetrievalService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Исполнитель сквозного сценария: прогоняет план {@link JobPlanner} по шагам,
 * собирает результаты и диагностику каждого шага в {@link PipelineResult}.
 * Любой сбой шага фиксируется как FAILED outcome и не останавливает последующие
 * независимые шаги; итоговый статус конвейера — FAILED при наличии хотя бы одного сбоя.
 */
public class PipelineOrchestrator {

    private final JobPlanner planner;
    private final IngestionService ingestion;
    private final KnowledgeService knowledge;
    private final ContentRepository contents;
    private final HybridRetrievalService retrieval;
    private final ContractAgent contractAgent;

    public PipelineOrchestrator(JobPlanner planner, IngestionService ingestion, KnowledgeService knowledge,
                                ContentRepository contents, HybridRetrievalService retrieval,
                                ContractAgent contractAgent) {
        this.planner = planner;
        this.ingestion = ingestion;
        this.knowledge = knowledge;
        this.contents = contents;
        this.retrieval = retrieval;
        this.contractAgent = contractAgent;
    }

    public JobPlanner planner() {
        return planner;
    }

    public PipelineResult run(PipelineRequest request) {
        return run(request, null);
    }

    /**
     * Runs pipeline. If preIngested is provided, INGEST step reuses it (preserving segments/metadata)
     * instead of rebuilding content from plain text.
     */
    public PipelineResult run(PipelineRequest request, NormalizedContent preIngested) {
        PipelineRequest safe = request == null
                ? PipelineRequest.text("system", "unknown", "empty", "")
                : request;
        String tenantId = safe.tenantId() == null ? "system" : safe.tenantId();
        String jobId = Ids.random();
        Instant started = Instant.now();
        List<PlanStep> plan = planner.plan(safe);
        List<StepOutcome> outcomes = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        NormalizedContent content = preIngested;
        String contentId = content == null ? null : content.contentId();
        KnowledgeValidator.ValidatedExtraction extraction = null;
        KnowledgeService.PersistedResult persisted = null;
        KnowledgeService.IndexResult indexed = null;
        RetrievalResult retrievalResult = null;
        ContractDraft draft = null;

        for (PlanStep step : plan) {
            long stepStart = System.nanoTime();
            try {
                switch (step.type()) {
                    case INGEST -> {
                        if (content == null) {
                            content = ingest(safe);
                            if (safe.persist()) {
                                contents.save(content);
                            }
                        } else if (safe.persist()) {
                            contents.save(content);
                        }
                        contentId = content.contentId();
                        stepCompleted(outcomes, step, stepStart, Map.of("contentId", contentId,
                                "sourceType", content.sourceType().name(), "chars", content.text().length(),
                                "segments", content.segments().size()));
                    }
                    case INTERPRET -> {
                        extraction = knowledge.extract(content);
                        stepCompleted(outcomes, step, stepStart, summaryOf(extraction));
                    }
                    case PERSIST -> {
                        persisted = knowledge.persist(tenantId, content, extraction);
                        stepCompleted(outcomes, step, stepStart, Map.of(
                                "entities", persisted.entities(), "facts", persisted.facts(),
                                "relations", persisted.relations()));
                    }
                    case INDEX -> {
                        indexed = knowledge.index(tenantId, content, extraction);
                        stepCompleted(outcomes, step, stepStart, Map.of(
                                "items", indexed.items(), "model", indexed.model()));
                    }
                    case RETRIEVE -> {
                        RetrievalQuery query = toQuery(safe.contractRequest());
                        retrievalResult = retrieval.search(tenantId, query);
                        stepCompleted(outcomes, step, stepStart, Map.of(
                                "query", query.text(), "items", retrievalResult.items().size(),
                                "diagnostics", retrievalResult.diagnostics()));
                    }
                    case DRAFT -> {
                        draft = contractAgent.draft(tenantId, safe.contractRequest(), retrievalResult);
                        stepCompleted(outcomes, step, stepStart, Map.of(
                                "title", draft.title(), "sections", draft.sections().size(),
                                "sources", draft.sources().size()));
                    }
                    default -> throw new IllegalStateException("Неизвестный шаг: " + step.type());
                }
            } catch (RuntimeException e) {
                outcomes.add(StepOutcome.failed(step, messageOf(e), elapsed(stepStart)));
                errors.add(step.type() + ": " + messageOf(e));
            }
        }

        Instant finished = Instant.now();
        JobStatus status = errors.isEmpty() ? JobStatus.COMPLETED : JobStatus.FAILED;
        return new PipelineResult(jobId, tenantId, status, contentId, outcomes,
                safe.buildContract() ? extractionSummary(extraction, persisted, indexed) : Map.of(),
                retrievalResult, draft, errors, started, finished);
    }

    private NormalizedContent ingest(PipelineRequest request) {
        if (request.sourceType() != null && request.sourceType() != com.enterprise.memory.domain.model.SourceType.TEXT) {
            return ingestion.ingestBytes(request.tenantId(), request.sourceId(),
                    request.title() == null ? request.sourceId() : request.title().replace(' ', '_'),
                    request.metadata().getOrDefault("contentType", "application/octet-stream"),
                    request.text() == null ? new byte[0] : request.text().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    request.title(), "ru", request.metadata(), request.metadata());
        }
        return ingestion.ingestText(request.tenantId(), request.sourceId(), request.title(),
                request.text(), "ru", request.metadata());
    }

    private RetrievalQuery toQuery(ContractDraftRequest contractRequest) {
        List<String> parts = new ArrayList<>();
        if (contractRequest != null) {
            addIfPresent(parts, contractRequest.contractType());
            addIfPresent(parts, contractRequest.counterparty());
            addIfPresent(parts, contractRequest.title());
            addIfPresent(parts, contractRequest.instructions());
        }
        if (parts.isEmpty()) {
            parts.add("*");
        }
        int topK = contractRequest == null || contractRequest.topK() == null ? 10 : contractRequest.topK();
        return new RetrievalQuery(String.join(" ", parts), topK, Set.of(), null, true, 2, Set.of());
    }

    private static void addIfPresent(List<String> parts, String value) {
        if (value != null && !value.isBlank()) {
            parts.add(value);
        }
    }

    private static void stepCompleted(List<StepOutcome> outcomes, PlanStep step, long startNanos,
                                      Map<String, Object> detail) {
        outcomes.add(StepOutcome.completed(step, "готово", elapsed(startNanos), detail));
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static String messageOf(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    private static Map<String, Object> summaryOf(KnowledgeValidator.ValidatedExtraction extraction) {
        return new LinkedHashMap<>(extraction.summary());
    }

    private static Map<String, Object> extractionSummary(KnowledgeValidator.ValidatedExtraction extraction,
                                                         KnowledgeService.PersistedResult persisted,
                                                         KnowledgeService.IndexResult indexed) {
        Map<String, Object> summary = new LinkedHashMap<>();
        if (extraction != null) {
            summary.putAll(extraction.summary());
        }
        if (persisted != null) {
            summary.put("persistedEntities", persisted.entities());
            summary.put("persistedFacts", persisted.facts());
            summary.put("persistedRelations", persisted.relations());
        }
        if (indexed != null) {
            summary.put("indexedItems", indexed.items());
            summary.put("embeddingModel", indexed.model());
        }
        return summary;
    }
}