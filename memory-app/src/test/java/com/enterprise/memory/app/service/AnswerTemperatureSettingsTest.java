package com.enterprise.memory.app.service;

import com.enterprise.memory.domain.error.MemoryException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnswerTemperatureSettingsTest {

    @Test
    @DisplayName("Пустая настройка означает использование значения промпта")
    void blankConfigurationUsesPromptDefault() {
        AnswerTemperatureSettings settings = new AnswerTemperatureSettings("  ");

        assertThat(settings.configured()).isNull();
        assertThat(settings.configuredExplicitly()).isFalse();
        assertThat(settings.resolve(null, 0.7)).isEqualTo(0.7);
    }

    @Test
    @DisplayName("При пустой явной настройке используется fallback профиля (OPENAI_TEMPERATURE)")
    void fallbackIsUsedWhenExplicitSettingIsBlank() {
        AnswerTemperatureSettings fromFallback = new AnswerTemperatureSettings("", "0.4");
        assertThat(fromFallback.configured()).isEqualTo(0.4);
        assertThat(fromFallback.resolve(null, 0.7)).isEqualTo(0.4);

        AnswerTemperatureSettings explicitWins = new AnswerTemperatureSettings("0.8", "0.4");
        assertThat(explicitWins.configured()).isEqualTo(0.8);

        AnswerTemperatureSettings empty = new AnswerTemperatureSettings(" ", " ");
        assertThat(empty.configured()).isNull();
    }

    @Test
    @DisplayName("Серверная настройка применяется, но явная температура запроса важнее")
    void requestOverridesConfiguredValue() {
        AnswerTemperatureSettings settings = new AnswerTemperatureSettings("0,5");

        assertThat(settings.configured()).isEqualTo(0.5);
        assertThat(settings.resolve(null, 0.7)).isEqualTo(0.5);
        assertThat(settings.resolve(1.2, 0.7)).isEqualTo(1.2);
    }

    @Test
    @DisplayName("Граничные значения 0.0 и 2.0 допустимы, выход за диапазон отклоняется")
    void validatesRange() {
        assertThat(new AnswerTemperatureSettings("0").resolve(null, 0.3)).isZero();
        assertThat(new AnswerTemperatureSettings("2").resolve(null, 0.3)).isEqualTo(2.0);
        assertThatThrownBy(() -> new AnswerTemperatureSettings("-0.1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AnswerTemperatureSettings("abc"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AnswerTemperatureSettings("2.1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AnswerTemperatureSettings((Double) null)
                .resolve(3.0, 0.3))
                .isInstanceOf(MemoryException.class);
    }
}
