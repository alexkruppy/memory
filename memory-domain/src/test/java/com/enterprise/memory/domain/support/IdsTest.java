package com.enterprise.memory.domain.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IdsTest {

    @Test
    @DisplayName("deterministic возвращает одинаковый id для одинаковых ключей")
    void deterministicIsStable() {
        String a = Ids.deterministic("tenant", "entity", "ООО Ромашка");
        String b = Ids.deterministic("tenant", "entity", "ООО Ромашка");
        assertThat(a).isEqualTo(b);
    }

    @Test
    @DisplayName("deterministic учитывает различие ключей")
    void deterministicDiffers() {
        assertThat(Ids.deterministic("t1", "entity", "A"))
                .isNotEqualTo(Ids.deterministic("t2", "entity", "A"));
    }

    @Test
    @DisplayName("random возвращает уникальные UUID")
    void randomUnique() {
        assertThat(Ids.random()).isNotEqualTo(Ids.random());
    }
}
