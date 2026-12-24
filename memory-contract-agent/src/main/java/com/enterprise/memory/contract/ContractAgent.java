package com.enterprise.memory.contract;

import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.prompt.PromptTemplate;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.error.ValidationFailedException;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.port.DraftRepository;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.support.Ids;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Агент подготовки черновиков договоров. Работает в двух режимах:
 * <ul>
 *   <li><b>детерминированный</b> — разделы собираются по шаблону типа договора строго из
 *       подтверждённых фактов памяти (только то, что есть в фактах, без выдумывания);</li>
 *   <li><b>LLM</b> — через промпт {@code contract-sections}: модель формулирует разделы,
 *       вывод валидируется по JSON Schema и Java-проверками, все разделы привязаны к factIds.</li>
 * </ul>
 * В обоих режимах каждый раздел снабжается цитатами с трассировкой до источника
 * (sourceId, contentId, locator, quote), а результат сохраняется в DraftRepository.
 */
public class ContractAgent {

    static final String DRAFT_PROMPT = "contract-sections";

    private final LlmPort llm;
    private final PromptLibrary prompts;
    private final AiOutputParser parser;
    private final RetryExecutor retry;
    private final KnowledgeRepository knowledge;
    private final DraftRepository drafts;

    public ContractAgent(LlmPort llm, PromptLibrary prompts, AiOutputParser parser, RetryExecutor retry,
                         KnowledgeRepository knowledge, DraftRepository drafts) {
        this.llm = llm;
        this.prompts = prompts;
        this.parser = parser;
        this.retry = retry;
        this.knowledge = knowledge;
        this.drafts = drafts;
    }

    /**
     * Готовит черновик договора из релевантных фактов найденных поиском.
     *
     * @return готовый черновик (также сохранён в хранилище)
     */
    public ContractDraft draft(String tenantId, ContractDraftRequest request, RetrievalResult retrieval) {
        List<MemoryFact> facts = loadFacts(tenantId, retrieval, request);
        ContractDraft built = llm.deterministic()
                ? buildDeterministic(request, facts)
                : buildWithLlm(request, facts);
        ContractDraft enriched = enrich(request, built, facts);
        String draftId = Ids.deterministic(tenantId, "draft",
                request.effectiveTitle().toLowerCase(Locale.ROOT), request.contractType().toLowerCase(Locale.ROOT));
        drafts.save(tenantId, draftId, enriched);
        return enriched;
    }

    /** Загружает факты, на которые ссылается результат поиска и/или запрос. */
    private List<MemoryFact> loadFacts(String tenantId, RetrievalResult retrieval, ContractDraftRequest request) {
        LinkedHashSet<String> factIds = new LinkedHashSet<>();
        if (retrieval != null) {
            for (RetrievedItem item : retrieval.items()) {
                if (item.itemType() == RetrievalItemType.FACT) {
                    factIds.add(stripPrefix(item.id(), "fact:"));
                }
            }
        }
        List<MemoryFact> facts = new ArrayList<>();
        for (String factId : factIds) {
            knowledge.findFact(tenantId, factId).ifPresent(facts::add);
        }
        return facts;
    }

    // ----------- Детерминированный путь -----------

    ContractDraft buildDeterministic(ContractDraftRequest request, List<MemoryFact> facts) {
        List<String> warnings = new ArrayList<>();
        List<ContractDraft.ContractSection> sections = new ArrayList<>();
        String typeKey = typeKey(request.contractType());

        for (SectionSpec spec : templatesFor(typeKey)) {
            List<MemoryFact> matched = facts.stream().filter(spec.predicate).toList();
            if (matched.isEmpty()) {
                if (spec.required) {
                    warnings.add("Раздел «" + spec.heading + "» не сформирован: недостаточно подтверждённых фактов");
                }
                continue;
            }
            sections.add(section(spec.heading, matched));
        }

        if (facts.isEmpty()) {
            warnings.add("Не найдено подтверждённых фактов памяти для формирования черновика");
        }
        if (sections.isEmpty()) {
            warnings.add("Черновик собран без разделов — проверьте поступление контента и поиск");
        }
        return new ContractDraft(request.effectiveTitle(), request.contractType(),
                resolveParties(request, facts), sections, List.of(), "DRAFT", llm.modelId(), null, warnings);
    }

    private ContractDraft.ContractSection section(String heading, List<MemoryFact> facts) {
        List<String> lines = new ArrayList<>();
        List<ContractDraft.Citation> citations = new ArrayList<>();
        List<String> factIds = new ArrayList<>();
        for (MemoryFact fact : facts) {
            String content = fact.subjectName() + " " + fact.predicate() + ": "
                    + (fact.objectText() == null || fact.objectText().isBlank()
                    ? fact.value() == null ? "" : fact.value() : fact.objectText());
            if (!content.isBlank()) {
                lines.add(content);
            }
            factIds.add(fact.id());
            if (!fact.evidence().isEmpty()) {
                var evidence = fact.evidence().get(0);
                citations.add(new ContractDraft.Citation(fact.id(),
                        evidence.sourceId() == null ? fact.sourceId() : evidence.sourceId(),
                        evidence.locator(), evidence.quote()));
            }
        }
        String body = String.join("\n", lines);
        return new ContractDraft.ContractSection(heading, body, citations, factIds);
    }

    private static List<String> resolveParties(ContractDraftRequest request, List<MemoryFact> facts) {
        LinkedHashSet<String> parties = new LinkedHashSet<>();
        for (MemoryFact fact : facts) {
            if (fact.kind() == FactKind.PARTY && fact.objectText() != null && !fact.objectText().isBlank()) {
                for (String part : fact.objectText().split("\\s*,\\s*")) {
                    if (!part.isBlank()) {
                        parties.add(part);
                    }
                }
            }
        }
        if (request.counterparty() != null && !request.counterparty().isBlank()) {
            parties.add(request.counterparty());
        }
        return List.copyOf(parties);
    }

    /** Шаблоны разделов по типу договора: какие факты в какой раздел. */
    static List<SectionSpec> templatesFor(String typeKey) {
        Map<String, List<SectionSpec>> templates = new LinkedHashMap<>();
        templates.put("SUPPLY", List.of(
                new SectionSpec("Стороны договора", f -> f.kind() == FactKind.PARTY, true),
                new SectionSpec("Предмет договора", f -> f.kind() == FactKind.OBLIGATION
                        || f.kind() == FactKind.CONDITION, true),
                new SectionSpec("Цена и порядок расчётов", f -> f.kind() == FactKind.AMOUNT, true),
                new SectionSpec("Сроки и порядок исполнения", f -> f.kind() == FactKind.TERM
                        || f.kind() == FactKind.DEADLINE, false),
                new SectionSpec("Права и обязанности сторон", f -> f.kind() == FactKind.OBLIGATION, false),
                new SectionSpec("Прочие условия", f -> f.kind() == FactKind.MISC
                        || f.kind() == FactKind.CONTACT || f.kind() == FactKind.STATUS
                        || f.kind() == FactKind.LOCATION, false)));
        templates.put("SERVICE", List.of(
                new SectionSpec("Стороны договора", f -> f.kind() == FactKind.PARTY, true),
                new SectionSpec("Предмет договора", f -> f.kind() == FactKind.OBLIGATION
                        || f.kind() == FactKind.CONDITION, true),
                new SectionSpec("Стоимость услуг", f -> f.kind() == FactKind.AMOUNT, false),
                new SectionSpec("Сроки оказания услуг", f -> f.kind() == FactKind.TERM
                        || f.kind() == FactKind.DEADLINE, false),
                new SectionSpec("Прочие условия", f -> f.kind() == FactKind.MISC
                        || f.kind() == FactKind.STATUS, false)));
        templates.put("GENERAL", List.of(
                new SectionSpec("Стороны договора", f -> f.kind() == FactKind.PARTY, true),
                new SectionSpec("Предмет договора", f -> f.kind() == FactKind.OBLIGATION
                        || f.kind() == FactKind.CONDITION, true),
                new SectionSpec("Финансовые условия", f -> f.kind() == FactKind.AMOUNT, false),
                new SectionSpec("Сроки", f -> f.kind() == FactKind.TERM || f.kind() == FactKind.DEADLINE, false),
                new SectionSpec("Прочие условия", f -> f.kind() == FactKind.MISC
                        || f.kind() == FactKind.CONTACT || f.kind() == FactKind.STATUS
                        || f.kind() == FactKind.LOCATION, false)));
        return templates.getOrDefault(typeKey, templates.get("GENERAL"));
    }

    static String typeKey(String contractType) {
        if (contractType == null) {
            return "GENERAL";
        }
        String normalized = contractType.strip().toUpperCase(Locale.ROOT).replace('-', '_');
        if (normalized.contains("ПОСТАВ") || normalized.contains("SUPPL")) {
            return "SUPPLY";
        }
        if (normalized.contains("УСЛУГ") || normalized.contains("SERVICE")) {
            return "SERVICE";
        }
        return "GENERAL";
    }

    // ----------- Путь реальной LLM -----------

    ContractDraft buildWithLlm(ContractDraftRequest request, List<MemoryFact> facts) {
        PromptTemplate template = prompts.get(DRAFT_PROMPT);
        String factsJson = factSummaries(facts);
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("language", "ru");
        variables.put("contractType", request.contractType());
        variables.put("title", request.effectiveTitle());
        variables.put("counterparty", request.counterparty() == null ? "" : request.counterparty());
        variables.put("instructions", request.instructions() == null ? "" : request.instructions());
        variables.put("facts", factsJson);

        return retry.execute(DRAFT_PROMPT, () -> {
            PromptTemplate.RenderedPrompt rendered = template.format(variables);
            LlmPort.LlmResponse response = llm.complete(new LlmPort.LlmRequest(
                    template.id(), rendered.system(), rendered.user(), template.temperature(),
                    template.maxTokens(), variables));
            ContractDraft parsed = parser.parse(response.content(), template.schema(), ContractDraft.class);
            return new ContractDraft(parsed.title(), request.contractType(), resolveParties(request, facts),
                    parsed.sections(), List.of(), parsed.status(), response.model(), parsed.generatedAt(),
                    parsed.warnings());
        }, error -> error instanceof ValidationFailedException
                || (error instanceof com.enterprise.memory.domain.error.MemoryException m && m.retryable()));
    }

    private static String factSummaries(List<MemoryFact> facts) {
        List<Map<String, String>> summaries = new ArrayList<>();
        for (MemoryFact fact : facts) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("factId", fact.id());
            item.put("subject", fact.subjectName());
            item.put("predicate", fact.predicate());
            item.put("object", fact.objectText() == null ? "" : fact.objectText());
            item.put("value", fact.value() == null ? "" : fact.value());
            item.put("kind", fact.kind().name());
            summaries.add(item);
        }
        return com.enterprise.memory.ai.parse.JsonSupport.toJson(summaries);
    }

    // ----------- Обогащение и сохранение -----------

    /** Добавляет ссылки на источники и цитаты фактов; контроль того, что все factIds существуют. */
    private ContractDraft enrich(ContractDraftRequest request, ContractDraft built, List<MemoryFact> facts) {
        Map<String, MemoryFact> byId = new LinkedHashMap<>();
        for (MemoryFact fact : facts) {
            byId.put(fact.id(), fact);
        }
        Set<String> knownIds = byId.keySet();

        List<String> warnings = new ArrayList<>(built.warnings());
        Map<String, ContractDraft.SourceReference> sources = new LinkedHashMap<>();
        List<ContractDraft.ContractSection> sections = new ArrayList<>();
        for (ContractDraft.ContractSection section : built.sections()) {
            List<ContractDraft.Citation> citations = new ArrayList<>(section.citations());
            List<String> factIds = new ArrayList<>(section.factIds());
            for (String factId : section.factIds()) {
                MemoryFact fact = byId.get(factId);
                if (fact == null) {
                    warnings.add("Раздел «" + section.heading() + "» ссылается на неизвестный факт " + factId);
                    continue;
                }
                if (sources.containsKey(fact.sourceId())) {
                    continue;
                }
                if (!fact.evidence().isEmpty()) {
                    var evidence = fact.evidence().get(0);
                    sources.put(fact.sourceId(), new ContractDraft.SourceReference(
                            fact.sourceId(), evidence.contentId(), "FACT",
                            fact.subjectName() + " — " + fact.predicate()));
                }
                if (citations.isEmpty()) {
                    if (!fact.evidence().isEmpty()) {
                        var evidence = fact.evidence().get(0);
                        citations.add(new ContractDraft.Citation(fact.id(),
                                evidence.sourceId() == null ? fact.sourceId() : evidence.sourceId(),
                                evidence.locator(), evidence.quote()));
                    } else {
                        citations.add(new ContractDraft.Citation(fact.id(), fact.sourceId(), null, null));
                    }
                }
            }
            sections.add(new ContractDraft.ContractSection(section.heading(), section.body(), citations, factIds));
        }
        return new ContractDraft(built.title(), built.contractType(), built.parties(), sections,
                List.copyOf(sources.values()), built.status(),
                built.model() == null ? llm.modelId() : built.model(), built.generatedAt(), warnings);
    }

    private static String stripPrefix(String id, String prefix) {
        return id != null && id.startsWith(prefix) ? id.substring(prefix.length()) : id;
    }

    /** Описание раздела шаблона: заголовок и фильтр фактов. */
    record SectionSpec(String heading, Predicate<MemoryFact> predicate, boolean required) {
    }
}