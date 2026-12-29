package com.enterprise.memory.knowledge;

import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.knowledge.ontology.Ontology;
import com.enterprise.memory.store.inmemory.InMemoryKnowledgeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class EntityResolverTest {

    private static final String TENANT = "t-resolver";

    private InMemoryKnowledgeRepository repository;
    private Ontology ontology;
    private EntityResolver resolver;

    @BeforeEach
    void setUp() {
        repository = new InMemoryKnowledgeRepository();
        ontology = new Ontology();
        resolver = new EntityResolver(repository, ontology);
    }

    @Test
    @DisplayName("Онтологическая опечатка «карсь» привязывается к существующему «карась» и получает алиас")
    void ontologyTypoReusesExistingEntity() {
        var first = resolver.resolve(TENANT, extracted("карась", "PRODUCT"), "src-1", "");
        assertThat(first.created()).isTrue();
        assertThat(first.kind()).isEqualTo(EntityKind.PRODUCT);
        assertThat(first.ontologyAttributes())
                .containsEntry(Ontology.ATTR_CLASS, "FISH")
                .containsEntry(Ontology.ATTR_LABEL, "Рыба");
        save(first);

        var typo = resolver.resolve(TENANT, extracted("карсь", "OTHER"), "src-2", "В пруду поймали карся");
        assertThat(typo.created()).isFalse();
        assertThat(typo.entityId()).isEqualTo(first.entityId());
        assertThat(typo.name()).isEqualTo("карась");
        assertThat(typo.kind()).isEqualTo(EntityKind.PRODUCT);
        assertThat(typo.ontologyCorrected()).isTrue();
        assertThat(typo.newAliases()).contains("карсь");
        assertThat(typo.aliasesToSave()).extracting("normalizedAlias").contains("карсь");
        assertThat(typo.mergeCandidate()).isNull();
    }

    @Test
    @DisplayName("Общая опечатка из одной правки автоматически объединяется без онтологии")
    void fuzzySingleEditAutoMerges() {
        var first = resolver.resolve(TENANT, extracted("ондатра", "PRODUCT"), "src-1", "");
        save(first);

        var typo = resolver.resolve(TENANT, extracted("ондатр", "PRODUCT"), "src-2", "");
        assertThat(typo.created()).isFalse();
        assertThat(typo.entityId()).isEqualTo(first.entityId());
        assertThat(typo.name()).isEqualTo("ондатра");
        assertThat(typo.matchReason()).contains("автообъединение");
        assertThat(typo.aliasesToSave()).isNotEmpty();
    }

    @Test
    @DisplayName("Сомнительная пара с отличающейся первой буквой попадает в очередь проверки")
    void ambiguousFuzzyPairCreatesReviewCandidate() {
        var first = resolver.resolve(TENANT, extracted("ондатра", "PRODUCT"), "src-1", "");
        save(first);

        var candidate = resolver.resolve(TENANT, extracted("андатра", "PRODUCT"), "src-2", "");
        assertThat(candidate.created()).isTrue();
        assertThat(candidate.entityId()).isNotEqualTo(first.entityId());
        assertThat(candidate.mergeCandidate()).isNotNull();
        assertThat(candidate.mergeCandidate().status()).isEqualTo(EntityMergeCandidate.PENDING);
        assertThat(candidate.mergeCandidate().sourceName()).isEqualTo("андатра");
        assertThat(candidate.mergeCandidate().targetName()).isEqualTo("ондатра");
    }

    @Test
    @DisplayName("Разные типы без совместимых классов не склеиваются")
    void incompatibleKindsDoNotMerge() {
        var first = resolver.resolve(TENANT, extracted("мосток", "LOCATION"), "src-1", "");
        save(first);

        var other = resolver.resolve(TENANT, extracted("мостка", "PERSON"), "src-2", "");
        assertThat(other.created()).isTrue();
        assertThat(other.entityId()).isNotEqualTo(first.entityId());
    }

    @Test
    @DisplayName("Количественная группа «большинство людей» привязывается к существующей сущности «люди»")
    void quantifiedGroupResolvesToExistingEntityAndAddsAlias() {
        var people = resolver.resolve(TENANT, extracted("люди", "PERSON"), "src-1", "");
        save(people);

        var quantified = resolver.resolve(TENANT,
                new ExtractedEntity("большинство людей", "OTHER", List.of(), Map.of(), 0.8,
                        "большинство людей живут в средней полосе"),
                "src-2", "большинство людей живут в средней полосе");

        assertThat(quantified.created()).isFalse();
        assertThat(quantified.entityId()).isEqualTo(people.entityId());
        assertThat(quantified.name()).isEqualTo("люди");
        assertThat(quantified.newAliases()).contains("большинство людей");
        assertThat(quantified.aliasesToSave()).extracting("normalizedAlias")
                .contains("большинство людей");
        assertThat(quantified.matchReason()).contains("количественной группы");
    }

    @Test
    @DisplayName("Точное имя «люди» PERSON и ROLE не создаёт дубль")
    void exactSameNamePersonAndRoleResolvesToOneEntity() {
        var people = resolver.resolve(TENANT, extracted("люди", "PERSON"), "src-1", "");
        save(people);

        var role = resolver.resolve(TENANT, extracted("люди", "ROLE"), "src-2", "люди косят траву");

        assertThat(role.created()).isFalse();
        assertThat(role.entityId()).isEqualTo(people.entityId());
        assertThat(role.kind()).isEqualTo(EntityKind.PERSON);
        assertThat(role.ontologyAttributes()).containsEntry(Ontology.ATTR_CLASS, "PERSON");
        assertThat(role.matchReason()).contains("точное совпадение");
    }

    private void save(EntityResolver.Resolution resolution) {
        MemoryEntity entity = new MemoryEntity(resolution.entityId(), TENANT, resolution.name(),
                resolution.canonicalName(), resolution.kind(), resolution.newAliases(),
                resolution.ontologyAttributes(), resolution.confidence(), "src",
                Instant.parse("2026-01-01T00:00:00Z"), List.of());
        repository.saveEntities(TENANT, List.of(entity));
        repository.saveEntityAliases(TENANT, resolution.aliasesToSave());
    }

    private static ExtractedEntity extracted(String name, String kind) {
        return new ExtractedEntity(name, kind, List.of(), Map.of(), 0.8, null);
    }

    @SuppressWarnings("unused")
    private static String canonical(String name) {
        return TextSupport.canonicalize(name);
    }
}
