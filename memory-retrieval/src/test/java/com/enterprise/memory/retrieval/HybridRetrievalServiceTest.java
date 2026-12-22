package com.enterprise.memory.retrieval;

import com.enterprise.memory.domain.model.Evidence;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.store.inmemory.InMemoryContentRepository;
import com.enterprise.memory.store.inmemory.InMemoryGraph;
import com.enterprise.memory.store.inmemory.InMemoryKnowledgeRepository;
import com.enterprise.memory.store.inmemory.InMemoryVectorIndex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class HybridRetrievalServiceTest {

    private HybridRetrievalService service;
    private InMemoryContentRepository contents;
    private InMemoryKnowledgeRepository knowledge;
    private InMemoryGraph graph;
    private InMemoryVectorIndex vectors;

    @BeforeEach
    void setUp() {
        contents = new InMemoryContentRepository();
        knowledge = new InMemoryKnowledgeRepository();
        graph = new InMemoryGraph();
        vectors = new InMemoryVectorIndex();
        service = new HybridRetrievalService(new TestEmbedder(), vectors, contents, knowledge, graph);
    }

    private void seed() {
        contents.save(new NormalizedContent("c1", "t1", "src-1", SourceType.DOCUMENT, "Договор 45-2024",
                "Договор между ООО «Ромашка» и ООО «Вектор». ООО «Ромашка» обязуется оплатить 150 000 рублей.",
                "ru", Instant.parse("2026-01-01T00:00:00Z"), Map.of(), List.of()));

        MemoryEntity romashka = new MemoryEntity("e-romashka", "t1", "ООО «Ромашка»", "ооо ромашка",
                EntityKind.ORGANIZATION, Set.of(), Map.of(), 0.9, "src-1", Instant.now(), List.of());
        MemoryEntity vector = new MemoryEntity("e-vector", "t1", "ООО «Вектор»", "ооо вектор",
                EntityKind.ORGANIZATION, Set.of(), Map.of(), 0.9, "src-1", Instant.now(), List.of());
        MemoryEntity ivanov = new MemoryEntity("e-ivanov", "t1", "Иванов Иван Петрович", "иванов иван петрович",
                EntityKind.PERSON, Set.of(), Map.of(), 0.7, "src-1", Instant.now(), List.of());
        knowledge.saveEntities("t1", List.of(romashka, vector, ivanov));
        graph.upsertEntity("t1", romashka);
        graph.upsertEntity("t1", vector);
        graph.upsertEntity("t1", ivanov);

        MemoryFact amount = new MemoryFact("f-amount", "t1", "e-romashka", "ООО «Ромашка»", "сумма",
                FactKind.AMOUNT, "150 000 рублей", null, "150 000 рублей", null, null, 0.85, "src-1",
                Instant.now(), List.of(Evidence.of("src-1", "c1", "обязуется оплатить 150 000 рублей", 0.85)));
        knowledge.saveFacts("t1", List.of(amount));

        graph.upsertRelation("t1", new EntityRelation("r1", "t1", "e-romashka", "ООО «Ромашка»",
                "e-vector", "ООО «Вектор»", RelationKind.RELATED_TO, 0.8, List.of(), Instant.now()));

        var embedder = new TestEmbedder();
        vectors.upsert("t1", "content:c1", RetrievalItemType.CONTENT, "Договор 45-2024",
                embedder.embed("Договор между ООО Ромашка и ООО Вектор Ромашка оплатит 150 000 рублей"),
                Map.of("contentId", "c1", "sourceId", "src-1", "title", "Договор 45-2024"));
        vectors.upsert("t1", "fact:f-amount", RetrievalItemType.FACT, "ООО «Ромашка» сумма: 150 000 рублей",
                embedder.embed("ООО Ромашка сумма 150 000 рублей"),
                Map.of("contentId", "c1", "sourceId", "src-1", "factId", "f-amount",
                        "subjectId", "e-romashka", "title", "ООО «Ромашка» — сумма"));
        vectors.upsert("t1", "entity:e-romashka", RetrievalItemType.ENTITY, "ООО «Ромашка» (ORGANIZATION)",
                embedder.embed("ООО Ромашка"),
                Map.of("contentId", "c1", "sourceId", "src-1", "entityId", "e-romashka", "title", "ООО «Ромашка»"));
    }

    @Test
    @DisplayName("Гибридный поиск возвращает факт и контент с компонентными оценками")
    void searchMixesVectorTextAndGraph() {
        seed();
        RetrievalResult result = service.search("t1", RetrievalQuery.simple("Ромашка оплатит 150 000 рублей", 10));

        assertThat(result.items()).isNotEmpty();
        assertThat(result.items()).allSatisfy(i -> assertThat(i.score()).isPositive());
        assertThat(result.diagnostics()).containsKeys("vector", "text", "graph");
        assertThat(result.items()).anyMatch(i -> i.itemType() == RetrievalItemType.FACT
                && i.text().contains("150 000"));
        assertThat(result.items()).anyMatch(i -> i.itemType() == RetrievalItemType.CONTENT);
    }

    @Test
    @DisplayName("Поиск по id сущности добавляет соседей из графа")
    void graphExpansionByEntityId() {
        seed();
        RetrievalResult result = service.search("t1",
                new RetrievalQuery("", 10, Set.of(), "e-romashka", true, 2, Set.of()));

        assertThat(result.items()).extracting(RetrievedItem::itemType)
                .contains(RetrievalItemType.ENTITY);
        assertThat(result.items()).anyMatch(i -> i.text().contains("Вектор"));
        assertThat((Integer) result.diagnostics().get("graph")).isPositive();
    }

    @Test
    @DisplayName("Пустой текст без сущности не даёт результатов")
    void emptyQueryReturnsNothing() {
        seed();
        RetrievalResult result = service.search("t1", new RetrievalQuery("", 5, Set.of(), null, true, 2, Set.of()));
        assertThat(result.isEmpty()).isTrue();
        assertThat((Integer) result.diagnostics().get("vector")).isZero();
        assertThat((Integer) result.diagnostics().get("text")).isZero();
    }

    @Test
    @DisplayName("Вопрос в косвенном падеже находит загруженную речь по основе слова")
    void inflectedQuestionFindsContent() {
        contents.save(new NormalizedContent("c-sausage", "t1", "voice-1797968839782", SourceType.AUDIO,
                "voice.webm", "Сорокопчёные колбасы покупайте на азон по выгодным ценам. "
                + "Быстрая и бесплатная доставка. Стартовая цена 50 рублей.",
                "ru", Instant.parse("2026-12-22T19:47:46Z"), Map.of(), List.of()));
        contents.save(new NormalizedContent("c-java", "t1", "doc-java", SourceType.DOCUMENT,
                "developer.pdf", "Java разработчик, микросервисы и архитектура систем.",
                "ru", Instant.parse("2026-12-22T19:48:00Z"), Map.of(), List.of()));

        RetrievalResult result = service.search("t1",
                RetrievalQuery.simple("Что ты знаешь о колбасе?", 8));

        assertThat(result.items()).anyMatch(i -> i.itemType() == RetrievalItemType.CONTENT
                && "voice-1797968839782".equals(i.sourceId())
                && i.text().contains("колбас"));
        assertThat(result.items()).noneMatch(i -> "doc-java".equals(i.sourceId()));
    }

    @Test
    @DisplayName("RRF стабильно объединяет ранжирования разных каналов")
    void rrfMergeWorks() {
        var one = List.of(
                new RetrievedItem(RetrievalItemType.FACT, "f1", "t", "text", 0.9, "s", "c", null, null, Map.of()),
                new RetrievedItem(RetrievalItemType.FACT, "f2", "t", "text", 0.7, "s", "c", null, null, Map.of()));
        var two = List.of(
                new RetrievedItem(RetrievalItemType.FACT, "f2", "t", "text", 1.0, "s", "c", null, null, Map.of()),
                new RetrievedItem(RetrievalItemType.FACT, "f3", "t", "text", 0.6, "s", "c", null, null, Map.of()));
        Map<String, RetrievedItem> merged = new java.util.LinkedHashMap<>();
        HybridRetrievalService.merge(merged, one, "vector");
        HybridRetrievalService.merge(merged, two, "text");

        assertThat(merged).containsKeys("FACT|f1", "FACT|f2", "FACT|f3");
        assertThat(merged.get("FACT|f2").score()).isEqualTo(
                merged.get("FACT|f1").score() + merged.get("FACT|f3").score());
        assertThat(merged.get("FACT|f2").componentScores()).containsKeys("vector", "text");
    }

    /** Детерминированный тестовый эмбеддер: нормализованный мешок токенов. */
    static final class TestEmbedder implements EmbeddingPort {
        private static final int DIM = 64;

        @Override
        public String modelId() {
            return "test-embedder";
        }

        @Override
        public int dimensions() {
            return DIM;
        }

        @Override
        public float[] embed(String text) {
            float[] v = new float[DIM];
            for (String token : TextSupport.tokens(text == null ? "" : text)) {
                int h = token.hashCode();
                v[Math.floorMod(h, DIM)] += (h & 1) == 0 ? 1.0f : -1.0f;
            }
            double norm = 0;
            for (float x : v) {
                norm += x * x;
            }
            if (norm == 0) {
                return v;
            }
            for (int i = 0; i < v.length; i++) {
                v[i] = (float) (v[i] / Math.sqrt(norm));
            }
            return v;
        }
    }
}