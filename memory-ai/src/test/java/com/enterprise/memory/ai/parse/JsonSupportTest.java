package com.enterprise.memory.ai.parse;

import com.enterprise.memory.domain.error.AiInvocationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonSupportTest {

    @Test
    @DisplayName("Извлекает объект из markdown-ограждения")
    void extractsFromFence() {
        String raw = "```json\n{\"a\":1}\n```";
        assertThat(JsonSupport.extractJsonObject(raw)).isEqualTo("{\"a\":1}");
    }

    @Test
    @DisplayName("Игнорирует пояснения вокруг JSON и балансирует вложенность")
    void extractsNestedObject() {
        String raw = "Вот ответ: {\"a\":{\"b\":[1,2,{\"c\":\"}\"}]}} готово";
        assertThat(JsonSupport.extractJsonObject(raw))
                .isEqualTo("{\"a\":{\"b\":[1,2,{\"c\":\"}\"}]}}");
    }

    @Test
    @DisplayName("Корректно обрабатывает скобки внутри строк с экранированием")
    void handlesEscapedQuotes() {
        String raw = "{\"text\":\"он сказал \\\"{привет}\\\"\"}";
        assertThat(JsonSupport.readTree(raw).get("text").asString()).contains("{привет}");
    }

    @Test
    @DisplayName("Пустой или не содержащий JSON ответ отклоняется")
    void rejectsInvalid() {
        assertThatThrownBy(() -> JsonSupport.extractJsonObject(""))
                .isInstanceOf(AiInvocationException.class);
        assertThatThrownBy(() -> JsonSupport.extractJsonObject("нет json"))
                .isInstanceOf(AiInvocationException.class);
    }
}
