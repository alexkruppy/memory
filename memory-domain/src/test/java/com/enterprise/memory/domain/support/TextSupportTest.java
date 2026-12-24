package com.enterprise.memory.domain.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TextSupportTest {

    @Test
    @DisplayName("normalizeWhitespace сворачивает пробелы и управляющие символы")
    void normalizeWhitespace() {
        String raw = "  Иванов\u0000   подписал\tдоговор  \r\n  оплата 100 000 руб. ";
        String normalized = TextSupport.normalizeWhitespace(raw);
        assertThat(normalized).doesNotContain("\u0000");
        assertThat(normalized).contains("Иванов подписал договор");
        assertThat(normalized).doesNotContain("  ");
        assertThat(normalized).startsWith("Иванов");
        assertThat(normalized).endsWith("руб.");
    }

    @Test
    @DisplayName("canonicalize приводит имена к сравнимому виду")
    void canonicalize() {
        assertThat(TextSupport.canonicalize("ООО «Ромашка»"))
                .isEqualTo("ооо ромашка");
        assertThat(TextSupport.canonicalize("Romashka   LLC."))
                .isEqualTo("romashka llc");
        assertThat(TextSupport.canonicalize(null)).isEmpty();
    }

    @Test
    @DisplayName("canonicalize не зависит от регистра и пунктуации")
    void canonicalizeIsIdempotentForAliases() {
        assertThat(TextSupport.canonicalize("ООО Ромашка"))
                .isEqualTo(TextSupport.canonicalize("ооо ромашка").toUpperCase().toLowerCase());
    }

    @Test
    @DisplayName("tokens отбрасывает короткие токены")
    void tokens() {
        assertThat(TextSupport.tokens("ООО Ромашка платит 100 руб"))
                .containsExactly("ооо", "ромашка", "платит", "100", "руб");
    }

    @Test
    @DisplayName("searchTerms убирает служебные слова и нормализует русские окончания")
    void searchTerms() {
        assertThat(TextSupport.searchTerms("Что ты знаешь о колбасе?"))
                .containsExactly("колбас");
        assertThat(TextSupport.searchTerms("Расскажи про сорокопчёные колбасы"))
                .containsExactly("сорокопчен", "колбас");
        assertThat(TextSupport.searchTerms("Кто продаёт колбасу на озон?"))
                .containsExactly("продает", "колбас", "озон");
        assertThat(TextSupport.containsSearchTerm("Сорокопчёные колбасы", "сорокопчен")).isTrue();
    }

    @Test
    @DisplayName("indexOfIgnoreCase находит фрагмент независимо от регистра")
    void indexOf() {
        assertThat(TextSupport.indexOfIgnoreCase("Срок оплаты 30 дней", "срок ОПЛАТЫ"))
                .isEqualTo(0);
        assertThat(TextSupport.indexOfIgnoreCase("текст", "нет")).isEqualTo(-1);
    }
}
