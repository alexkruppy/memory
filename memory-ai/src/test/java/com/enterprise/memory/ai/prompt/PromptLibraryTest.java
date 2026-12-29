package com.enterprise.memory.ai.prompt;

import com.enterprise.memory.domain.error.MemoryException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PromptLibraryTest {

    private final PromptLibrary library = new PromptLibrary();

    @Test
    @DisplayName("Библиотека загружает все промпты из classpath")
    void loadsTemplates() {
        assertThat(library.ids())
                .contains("knowledge-extraction", "content-summary", "contract-sections",
                        "answer-with-citations", "free-style");
        PromptTemplate freeStyle = library.get("free-style");
        assertThat(freeStyle.temperature()).isPositive();
        assertThat(freeStyle.system()).contains("свободном стиле");
        assertThat(freeStyle.user()).contains("{{question}}");
    }

    @Test
    @DisplayName("Front-matter разбирается: версия, схема, параметры")
    void parsesFrontMatter() {
        PromptTemplate template = library.get("knowledge-extraction");
        assertThat(template.version()).isEqualTo("1.3.1");
        assertThat(template.schema()).isEqualTo("extraction.schema.json");
        assertThat(template.temperature()).isEqualTo(0.0);
        assertThat(template.system()).contains("JSON");
        assertThat(template.system()).contains("любого содержательного текста");
        assertThat(template.system()).contains("RELATED_TO");
        assertThat(template.system()).contains("охотники");
        assertThat(template.system()).contains("именительном падеже");
        assertThat(template.system()).contains("большинство людей");
        assertThat(template.system()).contains("косят траву");
        assertThat(template.user()).contains("{{content}}");
    }

    @Test
    @DisplayName("Плейсхолдеры подставляются, отсутствующие становятся пустыми")
    void rendersPlaceholders() {
        PromptTemplate template = library.get("knowledge-extraction");
        PromptTemplate.RenderedPrompt rendered = template.format(Map.of(
                "language", "ru",
                "sourceId", "src-1",
                "sourceType", "TEXT",
                "title", "Заметка",
                "content", "ООО «Ромашка» оплатит 10000 рублей."));
        assertThat(rendered.user()).contains("src-1").contains("ООО «Ромашка»");
        assertThat(rendered.system()).contains("ru");
        assertThat(rendered.user()).doesNotContain("{{");
    }

    @Test
    @DisplayName("Неизвестный промпт приводит к понятной ошибке")
    void unknownPrompt() {
        assertThatThrownBy(() -> library.get("missing"))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("missing");
    }

    @Test
    @DisplayName("render корректно обрабатывает фигурные скобки в значениях")
    void rendersBracesSafely() {
        String rendered = PromptTemplate.render("Тело: {{body}}", Map.of("body", "{\"a\":1}"));
        assertThat(rendered).isEqualTo("Тело: {\"a\":1}");
    }
}
