package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryVectorIndexTest {

    private final InMemoryVectorIndex index = new InMemoryVectorIndex();

    @Test
    @DisplayName("Поиск возвращает ближайшие векторы по косинусной близости")
    void searchByCosine() {
        index.upsert("t1", "a", RetrievalItemType.CONTENT, "текст а", new float[]{1, 0, 0}, Map.of("contentId", "c1"));
        index.upsert("t1", "b", RetrievalItemType.CONTENT, "текст b", new float[]{0, 1, 0}, Map.of("contentId", "c2"));
        index.upsert("t1", "c", RetrievalItemType.FACT, "текст c", new float[]{0, 0, 1}, Map.of());

        List<VectorIndexPort.VectorHit> hits = index.search("t1", new float[]{1, 0, 0}, 3, Set.of());
        assertThat(hits).hasSize(3);
        assertThat(hits.get(0).itemId()).isEqualTo("a");
        assertThat(hits.get(0).score()).isGreaterThan(hits.get(1).score());
    }

    @Test
    @DisplayName("Фильтр по типу элемента ограничивает выдачу")
    void filterByType() {
        index.upsert("t1", "a", RetrievalItemType.CONTENT, "текст а", new float[]{1, 0, 0}, Map.of());
        index.upsert("t1", "b", RetrievalItemType.FACT, "факт b", new float[]{0.9f, 0.1f, 0}, Map.of());
        List<VectorIndexPort.VectorHit> hits = index.search("t1", new float[]{1, 0, 0}, 10,
                Set.of(RetrievalItemType.FACT));
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).itemId()).isEqualTo("b");
    }

    @Test
    @DisplayName("Удаление по contentId и полная очистка тенанта")
    void deletes() {
        index.upsert("t1", "a", RetrievalItemType.CONTENT, "текст а", new float[]{1, 0, 0}, Map.of("contentId", "c1"));
        index.upsert("t1", "b", RetrievalItemType.CONTENT, "текст b", new float[]{0, 1, 0}, Map.of("contentId", "c2"));
        index.deleteByContent("t1", "c1");
        assertThat(index.search("t1", new float[]{1, 0, 0}, 10, Set.of())).hasSize(1);
        index.deleteAll("t1");
        assertThat(index.search("t1", new float[]{1, 0, 0}, 10, Set.of())).isEmpty();
    }
}