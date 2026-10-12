package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.RelationKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryGraphTest {

    private final InMemoryGraph graph = new InMemoryGraph();

    private static MemoryEntity entity(String id, String name) {
        return new MemoryEntity(id, "t1", name, name, EntityKind.ORGANIZATION, Set.of(), Map.of(),
                0.8, "src-1", Instant.now(), List.of());
    }

    @Test
    @DisplayName("Соседи на заданной глубине и связи сущности")
    void neighborsAndRelations() {
        MemoryEntity a = entity("a", "А");
        MemoryEntity b = entity("b", "Б");
        MemoryEntity c = entity("c", "В");
        for (var e : List.of(a, b, c)) {
            graph.upsertEntity("t1", e);
        }
        graph.upsertRelation("t1", rel("a", "b", RelationKind.PARTY_TO));
        graph.upsertRelation("t1", rel("b", "c", RelationKind.WORKS_FOR));

        assertThat(graph.neighbors("t1", "a", 1)).containsExactly("b");
        assertThat(graph.neighbors("t1", "a", 2)).containsExactlyInAnyOrder("b", "c");
        assertThat(graph.relations("t1", "b")).hasSize(2);
        assertThat(graph.countRelations("t1")).isEqualTo(2);
    }

    @Test
    @DisplayName("Полная очистка тенанта")
    void deleteAll() {
        graph.upsertEntity("t1", entity("a", "А"));
        graph.upsertRelation("t1", rel("a", "b", RelationKind.PARTY_TO));
        graph.upsertEntity("t2", entity("x", "X"));
        graph.deleteAll("t1");
        assertThat(graph.countRelations("t1")).isZero();
        assertThat(graph.neighbors("t1", "a", 2)).isEmpty();
        assertThat(graph.relations("t1", "a")).isEmpty();
        assertThat(graph.neighbors("t2", "x", 1)).isEmpty();
    }

    private static EntityRelation rel(String from, String to, RelationKind kind) {
        return new EntityRelation("rel-" + from + to, "t1", from, from, to, to, kind, 0.8, List.of(), Instant.now());
    }
}