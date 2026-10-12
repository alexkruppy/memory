package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.support.Ids;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryKnowledgeRepositoryTest {

    private final InMemoryKnowledgeRepository repo = new InMemoryKnowledgeRepository();

    private static MemoryEntity entity(String id, String name) {
        return new MemoryEntity(id, "t1", name, name, EntityKind.ORGANIZATION, Set.of(), Map.of(),
                0.8, "src-1", Instant.parse("2026-01-01T00:00:00Z"), List.of());
    }

    @Test
    @DisplayName("Сущности дедуплицируются по каноническому имени")
    void dedupeEntitiesByCanonical() {
        repo.saveEntities("t1", List.of(
                new MemoryEntity("e1", "t1", "ООО «Ромашка»", "ООО «Ромашка»", EntityKind.ORGANIZATION,
                        Set.of(), Map.of(), 0.8, "src-1", Instant.parse("2026-01-01T00:00:00Z"), List.of())));
        repo.saveEntities("t1", List.of(
                new MemoryEntity("e2", "t1", "ООО Ромашка", "ООО Ромашка", EntityKind.ORGANIZATION,
                        Set.of("Ромашка"), Map.of(), 0.9, "src-2", Instant.parse("2026-01-02T00:00:00Z"), List.of())));
        assertThat(repo.countEntities("t1")).isEqualTo(1);
        var found = repo.findEntityByCanonicalName("t1", "ООО Ромашка");
        assertThat(found).isPresent();
        assertThat(found.get().aliases()).contains("Ромашка");
        assertThat(found.get().confidence()).isEqualTo(0.9);
    }

    @Test
    @DisplayName("Факты ищутся по subject, source и полнотекстово")
    void factLookups() {
        MemoryEntity romashka = entity("e1", "ООО «Ромашка»");
        MemoryEntity vector = entity("e2", "ООО «Вектор»");
        repo.saveEntities("t1", List.of(romashka, vector));

        MemoryFact amount = new MemoryFact(Ids.deterministic("f1"), "t1", romashka.id(), romashka.name(),
                "сумма", FactKind.AMOUNT, "150 000 рублей", null, "150000", Instant.now(), null, 0.85,
                "src-1", Instant.now(), List.of());
        repo.saveFacts("t1", List.of(amount));

        assertThat(repo.findFactsBySubject("t1", romashka.id())).hasSize(1);
        assertThat(repo.findFact("t1", amount.id())).isPresent();
        assertThat(repo.findFactsBySource("t1", "src-1")).hasSize(1);
        assertThat(repo.searchFacts("t1", "150 000", 10)).hasSize(1);
        assertThat(repo.countFacts("t1")).isEqualTo(1);
    }

    @Test
    @DisplayName("Связи хранятся и ищутся по обеим сторонам")
    void relationsByEntity() {
        MemoryEntity romashka = entity("e1", "ООО «Ромашка»");
        MemoryEntity vector = entity("e2", "ООО «Вектор»");
        repo.saveEntities("t1", List.of(romashka, vector));
        EntityRelation rel = new EntityRelation(Ids.deterministic("r1"), "t1", romashka.id(), romashka.name(),
                vector.id(), vector.name(), RelationKind.PARTY_TO, 0.8, List.of(), Instant.now());
        repo.saveRelations("t1", List.of(rel));
        assertThat(repo.findAllRelations("t1", 10)).hasSize(1);
        assertThat(repo.findRelationsByEntity("t1", vector.id())).hasSize(1);
    }
}