package com.enterprise.memory.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelTest {

    @Test
    @DisplayName("Evidence запрещает confidence вне [0,1]")
    void evidenceConfidenceBounds() {
        assertThatThrownBy(() -> new Evidence("s", "c", null, "q", null, null, 1.5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Evidence.of("s", "c", "q", 0.5).confidence()).isEqualTo(0.5);
    }

    @Test
    @DisplayName("NormalizedContent нормализует текст и метаданные")
    void normalizedContentDefensive() {
        NormalizedContent c = new NormalizedContent("id", "t", "src", SourceType.TEXT, "T",
                "  привет  ", null, null, null, null);
        assertThat(c.text()).isEqualTo("привет");
        assertThat(c.language()).isEqualTo("und");
        assertThat(c.metadata()).isEmpty();
        assertThat(c.segments()).isEmpty();
    }

    @Test
    @DisplayName("Segment.audio формирует локатор с таймкодами")
    void segmentLocator() {
        Segment s = Segment.audio(0, "текст", Duration.ofSeconds(5), Duration.ofSeconds(65), "SPEAKER_1");
        assertThat(s.locator()).isEqualTo("audio:00:05-01:05");
        assertThat(Segment.page(0, "x", 3).locator()).isEqualTo("page:3");
    }
}
