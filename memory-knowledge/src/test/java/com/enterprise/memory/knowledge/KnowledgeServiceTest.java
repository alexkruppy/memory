package com.enterprise.memory.knowledge;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.ai.deterministic.DeterministicEmbeddingAdapter;
import com.enterprise.memory.ai.deterministic.DeterministicLlmClient;
import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.parse.JsonSchemaValidator;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeServiceTest {

    private static final String CONTRACT = """
            Договор № 45-2024 между ООО «Ромашка» и ООО «Вектор».
            ООО «Ромашка», в лице генерального директора Иванова Ивана Петровича, обязуется оплатить
            150 000 рублей не позднее 30.06.2024.
            Иванов Иван Петрович действует на основании Устава.
            Срок оказания услуг — 30 календарных дней с даты подписания.
            """;

    private KnowledgeRepository knowledge;
    private InMemoryGraph graph;
    private InMemoryVectorIndex vectors;
    private KnowledgeService service;
    private RetryExecutor retry;

    @BeforeEach
    void setUp() {
        knowledge = new InMemoryKnowledgeRepository();
        graph = new InMemoryGraph();
        vectors = new InMemoryVectorIndex();
        retry = new RetryExecutor(2, Duration.ZERO, 1.0, Duration.ofSeconds(5));
        AiInterpreter interpreter = new AiInterpreter(
                new DeterministicLlmClient(),
                new PromptLibrary(),
                new AiOutputParser(new JsonSchemaValidator()),
                new KnowledgeValidator(),
                retry);
        service = new KnowledgeService(interpreter, knowledge, graph, vectors,
                new DeterministicEmbeddingAdapter(64));
    }

    @AfterEach
    void tearDown() {
        retry.close();
    }

    private NormalizedContent content() {
        return new NormalizedContent("c1", "t1", "src-1", SourceType.DOCUMENT, "Договор 45-2024",
                CONTRACT, "ru", java.time.Instant.parse("2026-01-01T00:00:00Z"), Map.of("department", "legal"),
                List.of());
    }

    private NormalizedContent content(String id, String text) {
        return new NormalizedContent(id, "t1", "src-" + id, SourceType.DOCUMENT, "Заметка",
                text, "ru", java.time.Instant.parse("2026-01-01T00:00:00Z"), Map.of(), List.of());
    }

    private static KnowledgeValidator.ValidatedExtraction validated(ExtractionPayload payload) {
        return new KnowledgeValidator.ValidatedExtraction(payload, List.of(), List.of());
    }

    @Test
    @DisplayName("process: извлечение, сохранение и индексация одного прохода")
    void processesEndToEnd() {
        KnowledgeService.KnowledgeResult result = service.process("t1", content());

        assertThat(result.persisted().entities()).isGreaterThanOrEqualTo(4);
        assertThat(result.persisted().facts()).isGreaterThanOrEqualTo(4);
        assertThat(result.persisted().relations()).isGreaterThanOrEqualTo(2);
        assertThat(result.indexed().items()).isPositive();

        // знания доступны в хранилище
        assertThat(knowledge.countEntities("t1")).isEqualTo(result.persisted().entities());
        assertThat(knowledge.countFacts("t1")).isEqualTo(result.persisted().facts());
        assertThat(knowledge.findAllRelations("t1", 50)).hasSize(result.persisted().relations());
    }

    @Test
    @DisplayName("Граф знает сущностей и связи: соседи с глубиной")
    void graphSynced() {
        service.process("t1", content());

        var romashka = knowledge.findEntityByCanonicalName("t1", "ООО «Ромашка»");
        var vector = knowledge.findEntityByCanonicalName("t1", "ООО «Вектор»");
        assertThat(romashka).isPresent();
        assertThat(vector).isPresent();

        List<String> neighbors = graph.neighbors("t1", romashka.get().id(), 2);
        assertThat(neighbors).contains(vector.get().id());
        assertThat(graph.countRelations("t1")).isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("Векторный индекс заполнен фактами и сущностями")
    void vectorsIndexed() {
        service.process("t1", content());
        float[] query = new com.enterprise.memory.ai.deterministic.DeterministicEmbeddingAdapter(64)
                .embed("Ромашка оплатит 150 000 рублей");
        List<VectorIndexPort.VectorHit> hits = vectors.search("t1", query, 10,
                Set.of(RetrievalItemType.values()));
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).score()).isGreaterThan(0.0);
    }

    @Test
    @DisplayName("Повторная обработка того же источника идемпотентна по количеству сущностей")
    void reprocessingIsIdempotent() {
        service.process("t1", content());
        long entitiesAfterFirst = knowledge.countEntities("t1");
        long factsAfterFirst = knowledge.countFacts("t1");

        service.process("t1", content());

        assertThat(knowledge.countEntities("t1")).isEqualTo(entitiesAfterFirst);
        assertThat(knowledge.countFacts("t1")).isLessThanOrEqualTo(factsAfterFirst + 1);
    }

    @Test
    @DisplayName("Факты сохраняются с доказательствами, ссылающимися на источник")
    void factsHaveEvidence() {
        service.process("t1", content());

        var facts = knowledge.findAllFacts("t1", 100);
        assertThat(facts).isNotEmpty();
        assertThat(facts).allSatisfy(f -> {
            assertThat(f.sourceId()).isEqualTo("src-1");
            assertThat(f.evidence()).singleElement().satisfies(e -> {
                assertThat(e.sourceId()).isEqualTo("src-1");
                assertThat(e.contentId()).isEqualTo("c1");
            });
        });
        assertThat(facts).anyMatch(f -> f.kind() == FactKind.AMOUNT && f.objectText().contains("150"));
        assertThat(facts).anyMatch(f -> f.kind() == FactKind.DEADLINE);
    }

    @Test
    @DisplayName("Связи между организациями и договором сохраняются как PARTY_TO")
    void relationsPersisted() {
        service.process("t1", content());
        var relations = knowledge.findAllRelations("t1", 50);
        assertThat(relations).anyMatch(r -> r.kind() == RelationKind.PARTY_TO);
        assertThat(relations).anyMatch(r -> r.kind() == RelationKind.WORKS_FOR
                || r.kind() == RelationKind.REPRESENTS);
    }

    @Test
    @DisplayName("Связи строятся из фактов «субъект — действие — объект», а не из соседства слов")
    void buildsRelationsFromFactsForEachSubject() {
        String text = "Медведи и волки иногда едят людей.";
        NormalizedContent c = content("c-facts", text);
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("медведи", "OTHER", List.of(), Map.of(), 0.9, "Медведи"),
                new ExtractedEntity("волки", "OTHER", List.of(), Map.of(), 0.9, "волки"),
                new ExtractedEntity("люди", "PERSON", List.of(), Map.of(), 0.9, "людей")),
                List.of(
                        new ExtractedFact("медведи", "едят", "MISC", "людей", null, 0.9, text),
                        new ExtractedFact("волки", "едят", "MISC", "людей", null, 0.9, text)),
                List.of(), List.of());

        KnowledgeService.PersistedResult persisted = service.persist("t1", c, validated(payload));

        assertThat(persisted.relations()).isEqualTo(2);
        assertThat(knowledge.findAllRelations("t1", 50))
                .allSatisfy(r -> {
                    assertThat(r.kind()).isEqualTo(RelationKind.RELATED_TO);
                    assertThat(r.fromEntityId()).isNotEqualTo(r.toEntityId());
                })
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .containsExactlyInAnyOrder("медведи|люди", "волки|люди");
        assertThat(knowledge.findAllFacts("t1", 50))
                .allSatisfy(f -> assertThat(f.objectEntityId()).isNotBlank());
        assertThat(graph.countRelations("t1")).isEqualTo(2);
    }

    @Test
    @DisplayName("Связь из факта не дублирует явную связь и разрешает падежную форму объекта")
    void factRelationDoesNotDuplicateExplicitRelation() {
        String text = "Волки едят медведей, а медведи едят людей.";
        NormalizedContent c = content("c-explicit", text);
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("волки", "OTHER", List.of(), Map.of(), 0.9, "Волки"),
                new ExtractedEntity("медведи", "OTHER", List.of(), Map.of(), 0.9, "медведей"),
                new ExtractedEntity("люди", "PERSON", List.of(), Map.of(), 0.9, "людей")),
                List.of(
                        new ExtractedFact("волки", "едят", "MISC", "медведей", null, 0.9, text),
                        new ExtractedFact("медведи", "едят", "MISC", "людей", null, 0.9, text)),
                List.of(new ExtractedRelation("волки", "медведи", "RELATED_TO", 1.0, text)),
                List.of());

        KnowledgeService.PersistedResult persisted = service.persist("t1", c, validated(payload));

        assertThat(persisted.relations()).isEqualTo(2);
        assertThat(knowledge.findAllRelations("t1", 50))
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .containsExactlyInAnyOrder("волки|медведи", "медведи|люди");
    }

    @Test
    @DisplayName("Связь, ставшая петлёй после разрешения вариантов сущности, не сохраняется")
    void dropsRelationThatBecomesSelfLoopAfterResolution() {
        String text = "Карась и карсь — одна рыба.";
        NormalizedContent c = content("c-loop", text);
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("карась", "OTHER", List.of(), Map.of(), 0.9, "Карась"),
                new ExtractedEntity("карсь", "OTHER", List.of(), Map.of(), 0.9, "карсь")),
                List.of(),
                List.of(new ExtractedRelation("карась", "карсь", "RELATED_TO", 0.9, text)),
                List.of());

        KnowledgeService.PersistedResult persisted = service.persist("t1", c, validated(payload));

        assertThat(knowledge.countEntities("t1")).isEqualTo(1);
        assertThat(persisted.relations()).isZero();
        assertThat(knowledge.findAllRelations("t1", 50)).isEmpty();
        assertThat(graph.countRelations("t1")).isZero();
    }

    @Test
    @DisplayName("Fallback извлекает факт и связь для «люди иногда косят траву» при пустом ответе LLM")
    void fallbackExtractsFactAndRelationForGrassSentence() {
        seedEntity("e-people", "люди", EntityKind.PERSON);
        seedEntity("e-grass", "трава", EntityKind.PRODUCT);
        NormalizedContent c = content("c-grass", "люди иногда косят траву");

        KnowledgeService.KnowledgeResult result = service.process("t1", c);

        assertThat(result.extraction().warnings())
                .anyMatch(w -> w.contains("детерминированный разбор"));
        assertThat(knowledge.findAllFacts("t1", 50))
                .anySatisfy(f -> {
                    assertThat(f.subjectName()).isEqualTo("люди");
                    assertThat(f.predicate()).isEqualTo("косят");
                    assertThat(f.objectText()).isEqualTo("трава");
                    assertThat(f.objectEntityId()).isNotBlank();
                });
        assertThat(knowledge.findAllRelations("t1", 50))
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .contains("люди|трава");
        assertThat(knowledge.findAllRelations("t1", 50))
                .allSatisfy(r -> assertThat(r.fromEntityId()).isNotEqualTo(r.toEntityId()));
    }

    @Test
    @DisplayName("Fallback нормализует «большинство людей» в «люди» и связывает с местом")
    void fallbackNormalizesQuantifiedSubjectAndLocation() {
        seedEntity("e-people", "люди", EntityKind.PERSON);
        seedEntity("e-middle", "средняя полоса России", EntityKind.LOCATION);
        NormalizedContent c = content("c-quantified", "большинство людей живут в средней полосе россии");

        KnowledgeService.KnowledgeResult result = service.process("t1", c);

        assertThat(knowledge.findAllFacts("t1", 50))
                .anySatisfy(f -> {
                    assertThat(f.subjectName()).isEqualTo("люди");
                    assertThat(f.predicate()).isEqualTo("живут");
                    assertThat(f.objectText()).isEqualTo("средняя полоса России");
                    assertThat(f.objectEntityId()).isNotBlank();
                });
        assertThat(knowledge.findAllRelations("t1", 50))
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .contains("люди|средняя полоса России");
        assertThat(knowledge.findEntityByCanonicalName("t1", "люди")).get()
                .satisfies(entity -> assertThat(entity.aliases()).contains("большинство людей"));
        assertThat(result.persisted().relations()).isEqualTo(1);
    }

    @Test
    @DisplayName("Fallback работает по онтологии без LLM: волки едят зайцев")
    void fallbackUsesOntologyForSimpleSentence() {
        NormalizedContent c = content("c-wolves", "Волки едят зайцев");

        service.process("t1", c);

        assertThat(knowledge.findAllFacts("t1", 50))
                .anySatisfy(f -> {
                    assertThat(f.subjectName()).isEqualTo("волки");
                    assertThat(f.objectText()).isEqualTo("зайцы");
                });
        assertThat(knowledge.findAllRelations("t1", 50))
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .contains("волки|зайцы");
    }

    @Test
    @DisplayName("Fallback не создаёт связь из простого соседства слов без действия")
    void fallbackIgnoresCooccurrenceWithoutVerb() {
        seedEntity("e-people", "люди", EntityKind.PERSON);
        seedEntity("e-grass", "трава", EntityKind.PRODUCT);
        NormalizedContent c = content("c-no-verb", "люди и трава");

        KnowledgeService.KnowledgeResult result = service.process("t1", c);

        assertThat(result.extraction().factCount()).isZero();
        assertThat(knowledge.findAllFacts("t1", 50)).isEmpty();
        assertThat(knowledge.findAllRelations("t1", 50)).isEmpty();
    }

    @Test
    @DisplayName("prepare сопоставляет количественное подлежащее и падежный объект с сущностями payload")
    void prepareResolvesQuantifiedSubjectAndInflectedObject() {
        String text = "большинство людей живут в средней полосе россии";
        NormalizedContent c = content("c-prepare-quantified", text);
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("люди", "PERSON", List.of(), Map.of(), 0.9, text),
                new ExtractedEntity("большинство людей", "OTHER", List.of(), Map.of(), 0.8, text),
                new ExtractedEntity("средняя полоса России", "LOCATION", List.of(), Map.of(), 0.9, text)),
                List.of(new ExtractedFact("большинство людей", "живут", "LOCATION",
                        "средней полосе россии", null, 0.9, text)),
                List.of(), List.of());

        KnowledgeService.PersistedResult persisted = service.persist("t1", c, validated(payload));

        assertThat(persisted.relations()).isEqualTo(1);
        assertThat(knowledge.findAllFacts("t1", 50)).singleElement().satisfies(f -> {
            assertThat(f.subjectName()).isEqualTo("люди");
            assertThat(f.objectText()).isEqualTo("средней полосе россии");
            assertThat(f.objectEntityId()).isNotBlank();
        });
        assertThat(knowledge.findAllRelations("t1", 50))
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .containsExactly("люди|средняя полоса России");
        assertThat(knowledge.findEntityByCanonicalName("t1", "люди")).get()
                .satisfies(entity -> assertThat(entity.aliases()).contains("большинство людей"));
        assertThat(knowledge.findEntityByCanonicalName("t1", "большинство людей")).isEmpty();
    }

    @Test
    @DisplayName("prepare сохраняет количественную форму как алиас, даже если LLM вернула каноническое подлежащее")
    void preparePreservesQuantifiedAliasForCanonicalLlmSubject() {
        String text = "большинство людей живут в средней полосе россии";
        NormalizedContent c = content("c-canonical-quantified", text);
        ExtractionPayload payload = new ExtractionPayload("ru", "текст", List.of(
                new ExtractedEntity("люди", "PERSON", List.of(), Map.of(), 0.9, text),
                new ExtractedEntity("средняя полоса России", "LOCATION", List.of(), Map.of(), 0.9, text)),
                List.of(new ExtractedFact("люди", "живут", "LOCATION",
                        "средняя полоса России", null, 0.9, text)),
                List.of(), List.of());

        service.persist("t1", c, validated(payload));

        assertThat(knowledge.findEntityByCanonicalName("t1", "люди")).get()
                .satisfies(entity -> assertThat(entity.aliases()).contains("большинство людей"));
        assertThat(knowledge.findAllRelations("t1", 50))
                .extracting(r -> r.fromEntityName() + "|" + r.toEntityName())
                .containsExactly("люди|средняя полоса России");
    }

    private void seedEntity(String id, String name, EntityKind kind) {
        knowledge.saveEntities("t1", List.of(new MemoryEntity(id, "t1", name, name, kind,
                Set.of(), Map.of(), 0.9, "seed", java.time.Instant.parse("2026-01-01T00:00:00Z"), List.of())));
    }

    @Test
    @DisplayName("persist и index работают как отдельные шаги с одним извлечённым payload")
    void separatePersistAndIndexSteps() {
        NormalizedContent c = content();
        KnowledgeValidator.ValidatedExtraction extraction = service.extract(c);
        KnowledgeService.PersistedResult persisted = service.persist("t1", c, extraction);
        KnowledgeService.IndexResult indexed = service.index("t1", c, extraction);

        assertThat(persisted.entities()).isEqualTo(knowledge.countEntities("t1"));
        assertThat(indexed.items()).isPositive();
        assertThat(vectors.search("t1", new com.enterprise.memory.ai.deterministic.DeterministicEmbeddingAdapter(64)
                .embed("срок 30 дней"), 5, Set.of(RetrievalItemType.FACT))).isNotEmpty();
    }
}