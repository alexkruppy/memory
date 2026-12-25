package com.enterprise.memory.knowledge;

import com.enterprise.memory.ai.deterministic.DeterministicEmbeddingAdapter;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.knowledge.ontology.Ontology;
import com.enterprise.memory.store.inmemory.InMemoryGraph;
import com.enterprise.memory.store.inmemory.InMemoryKnowledgeRepository;
import com.enterprise.memory.store.inmemory.InMemoryVectorIndex;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class EntityMergeServiceTest {

    private static final String TENANT = "t-merge";
    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private InMemoryKnowledgeRepository repository;
    private InMemoryGraph graph;
    private InMemoryVectorIndex vectors;
    private DeterministicEmbeddingAdapter embeddings;
    private Ontology ontology;
    private EntityMergeService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryKnowledgeRepository();
        graph = new InMemoryGraph();
        vectors = new InMemoryVectorIndex();
        embeddings = new DeterministicEmbeddingAdapter(384);
        ontology = new Ontology();
        service = new EntityMergeService(repository, graph, vectors, embeddings, ontology);
    }

    @Test
    @DisplayName("Сканирование находит существующий дубль «карась»/«карсь», подтверждение переносит связи и алиасы")
    void scansAndMergesExistingOntologyDuplicate() {
        MemoryEntity target = entity("e-carass", "карась", "карась", EntityKind.PRODUCT,
                ontology.metadata("FISH", "карась"), 0.9, T0);
        MemoryEntity source = entity("e-karss", "карсь", "карсь", EntityKind.OTHER,
                ontology.metadata("FISH", "карась"), 0.7, T0.plusSeconds(60));
        MemoryEntity pond = entity("e-pond", "пруды", "пруды", EntityKind.LOCATION,
                ontology.metadata("WATER_BODY", "пруды"), 0.85, T0.minusSeconds(60));
        MemoryEntity hunt = entity("e-hunt", "охота", "охота", EntityKind.OTHER,
                ontology.metadata("ACTIVITY", "охота"), 0.8, T0.minusSeconds(60));
        repository.saveEntities(TENANT, List.of(target, source, pond, hunt));
        repository.saveRelations(TENANT, List.of(
                relation("r-1", source, pond, RelationKind.RELATED_TO),
                relation("r-2", target, pond, RelationKind.RELATED_TO),
                relation("r-3", hunt, source, RelationKind.RELATED_TO)));
        repository.saveFacts(TENANT, List.of(
                fact("f-1", source, "обитает в", pond),
                fact("f-2", target, "обитает в", pond)));

        EntityMergeService.ScanResult scan = service.scan(TENANT);
        assertThat(scan.candidatesFound()).isGreaterThanOrEqualTo(1);
        List<EntityMergeCandidate> pending = service.candidates(TENANT, EntityMergeCandidate.PENDING, 100);
        EntityMergeCandidate pair = pending.stream()
                .filter(c -> "карсь".equals(c.sourceName()) && "карась".equals(c.targetName()))
                .findFirst()
                .orElseThrow();
        assertThat(pair.score()).isEqualTo(1.0);

        EntityMergeCandidate approved = service.approve(TENANT, pair.id());
        assertThat(approved.status()).isEqualTo(EntityMergeCandidate.MERGED);
        assertThat(repository.findEntity(TENANT, source.id())).isEmpty();
        MemoryEntity merged = repository.findEntity(TENANT, target.id()).orElseThrow();
        assertThat(merged.name()).isEqualTo("карась");
        assertThat(merged.kind()).isEqualTo(EntityKind.PRODUCT);
        assertThat(merged.aliases()).contains("карсь");
        assertThat(repository.findEntityAliases(TENANT, "карсь"))
                .extracting("entityId").contains(target.id());

        List<EntityRelation> targetRelations = repository.findRelationsByEntity(TENANT, target.id());
        assertThat(targetRelations).hasSize(2);
        assertThat(targetRelations).allSatisfy(r -> {
            assertThat(r.fromEntityId()).isNotEqualTo(source.id());
            assertThat(r.toEntityId()).isNotEqualTo(source.id());
        });
        assertThat(targetRelations).extracting(EntityRelation::toEntityId).contains(pond.id());
        assertThat(targetRelations).extracting(EntityRelation::fromEntityId).contains(hunt.id());
        List<MemoryFact> facts = repository.findAllFacts(TENANT, 100);
        assertThat(facts).hasSize(1);
        assertThat(facts.get(0).subjectId()).isEqualTo(target.id());
        assertThat(facts.get(0).subjectName()).isEqualTo("карась");

        graph.deleteEntity(TENANT, "missing"); // сервис не должен падать на повторной синхронизации
        assertThat(graph.relations(TENANT, target.id())).hasSize(2);
        List<VectorIndexPort.VectorHit> hits = vectors.search(TENANT, embeddings.embed("карась карсь"),
                10, Set.of(RetrievalItemType.ENTITY));
        assertThat(hits).extracting(VectorIndexPort.VectorHit::itemId)
                .contains("entity:" + target.id())
                .doesNotContain("entity:" + source.id());
    }

    @Test
    @DisplayName("Прямое объединение обогащает старую сущность онтологией и обновляет вектор")
    void directMergeEnrichesLegacyEntityWithOntology() {
        MemoryEntity target = entity("e-legacy-target", "карась", "карась", EntityKind.OTHER, Map.of(), 0.8, T0);
        MemoryEntity source = entity("e-legacy-source", "карсь", "карсь", EntityKind.OTHER, Map.of(), 0.6,
                T0.plusSeconds(30));
        repository.saveEntities(TENANT, List.of(target, source));

        MemoryEntity merged = service.merge(TENANT, source.id(), target.id());
        assertThat(merged.kind()).isEqualTo(EntityKind.PRODUCT);
        assertThat(merged.attributes()).containsEntry(Ontology.ATTR_CLASS, "FISH")
                .containsEntry(Ontology.ATTR_TERM, "карась")
                .containsEntry(Ontology.ATTR_VERSION, ontology.version());
        MemoryEntity stored = repository.findEntity(TENANT, target.id()).orElseThrow();
        assertThat(stored.attributes()).containsEntry(Ontology.ATTR_CLASS, "FISH");
        List<VectorIndexPort.VectorHit> hits = vectors.search(TENANT, embeddings.embed("карась карсь"),
                10, Set.of(RetrievalItemType.ENTITY));
        assertThat(hits).extracting(VectorIndexPort.VectorHit::itemId)
                .contains("entity:" + target.id())
                .doesNotContain("entity:" + source.id());
        assertThat(hits.get(0).metadata()).containsEntry("ontologyClass", "FISH");
    }

    @Test
    @DisplayName("Отклонённый кандидат не объединяет сущности и не создаётся повторно сканированием")
    void rejectedCandidateIsPreserved() {
        MemoryEntity target = entity("e-ondatra", "ондатра", "ондатра", EntityKind.PRODUCT, Map.of(), 0.9, T0);
        MemoryEntity source = entity("e-andatra", "андатра", "андатра", EntityKind.PRODUCT, Map.of(), 0.7,
                T0.plusSeconds(60));
        repository.saveEntities(TENANT, List.of(target, source));

        service.scan(TENANT);
        List<EntityMergeCandidate> pending = service.candidates(TENANT, EntityMergeCandidate.PENDING, 100);
        assertThat(pending).isNotEmpty();
        EntityMergeCandidate pair = pending.get(0);
        EntityMergeCandidate rejected = service.reject(TENANT, pair.id());
        assertThat(rejected.status()).isEqualTo(EntityMergeCandidate.REJECTED);
        assertThat(service.candidates(TENANT, EntityMergeCandidate.PENDING, 100)).isEmpty();
        assertThat(repository.findEntity(TENANT, source.id())).isPresent();

        service.scan(TENANT);
        assertThat(service.candidates(TENANT, EntityMergeCandidate.PENDING, 100)).isEmpty();
        assertThat(service.candidates(TENANT, EntityMergeCandidate.REJECTED, 100)).hasSize(1);
    }

    private static MemoryEntity entity(String id, String name, String canonical, EntityKind kind,
                                       Map<String, String> attributes, double confidence, Instant createdAt) {
        return new MemoryEntity(id, TENANT, name, canonical, kind, Set.of(), attributes, confidence,
                "src-" + id, createdAt, List.of());
    }

    private static EntityRelation relation(String id, MemoryEntity from, MemoryEntity to, RelationKind kind) {
        return new EntityRelation(id, TENANT, from.id(), from.name(), to.id(), to.name(), kind, 0.8,
                List.of(), T0);
    }

    private static MemoryFact fact(String id, MemoryEntity subject, String predicate, MemoryEntity object) {
        return new MemoryFact(id, TENANT, subject.id(), subject.name(), predicate, FactKind.LOCATION,
                object.name(), object.id(), null, null, null, 0.8, "src-" + id, T0, List.of());
    }
}
