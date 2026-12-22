package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.SourceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryContentRepositoryTest {

    private final InMemoryContentRepository repo = new InMemoryContentRepository();

    private static NormalizedContent content(String id, String title, String text) {
        return new NormalizedContent(id, "t1", "src-" + id, SourceType.NOTE, title, text, "ru",
                Instant.parse("2026-01-01T00:00:00Z"), Map.of(), List.of());
    }

    @Test
    @DisplayName("Сохранение, поиск по id и счётчик")
    void saveFindCount() {
        repo.save(content("c1", "Заметка", "ООО «Ромашка» оплатит 10000 рублей."));
        assertThat(repo.find("t1", "c1")).isPresent();
        assertThat(repo.find("t1", "missing")).isEmpty();
        assertThat(repo.count("t1")).isEqualTo(1);
        assertThat(repo.count("other-tenant")).isZero();
    }

    @Test
    @DisplayName("Текстовый поиск по токенам полнотекстовый")
    void searchText() {
        repo.save(content("c1", "Договор", "ООО «Ромашка» оплатит 150 000 рублей не позднее 30.06.2024."));
        repo.save(content("c2", "Заметка", "Встреча с поставщиком перенесена."));
        List<NormalizedContent> hits = repo.searchText("t1", "ромашка оплатит", 10);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).contentId()).isEqualTo("c1");
        assertThat(repo.searchText("t1", "переговоры", 10)).isEmpty();
    }

    @Test
    @DisplayName("Текстовый поиск находит слово в другой падежной форме")
    void searchTextMatchesInflectedQuery() {
        repo.save(content("c1", "voice.webm",
                "Сорокопчёные колбасы покупайте на азон по выгодным ценам."));
        List<NormalizedContent> hits = repo.searchText("t1", "Что ты знаешь о колбасе?", 10);
        assertThat(hits).extracting(NormalizedContent::contentId).containsExactly("c1");
    }

    @Test
    @DisplayName("findAll возвращает последние по времени создания")
    void findAllOrdering() {
        Instant base = Instant.parse("2026-01-01T00:00:00Z");
        repo.save(new NormalizedContent("c1", "t1", "s1", SourceType.TEXT, "1", "текст один", "ru",
                base, Map.of(), List.of()));
        repo.save(new NormalizedContent("c2", "t1", "s2", SourceType.TEXT, "2", "текст два", "ru",
                base.plusSeconds(10), Map.of(), List.of()));
        assertThat(repo.findAll("t1", 10)).extracting(NormalizedContent::contentId)
                .containsExactly("c2", "c1");
    }
}