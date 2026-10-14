package com.enterprise.memory.store.json;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Регрессия: Jackson 2 не умеет java.time без JavaTimeModule, поэтому сериализация
 * объектов с Instant (например, ContractDraft в JdbcDraftRepository) падала.
 */
class StoreJsonTest {

    record Holder(String title, Instant at, Map<String, String> meta) {
    }

    @Test
    @DisplayName("Сериализация и чтение Instant в ISO-8601")
    void roundTripsInstant() {
        Instant at = Instant.parse("2026-02-01T10:00:00Z");
        Holder original = new Holder("Договор", at, Map.of("k", "v"));

        String json = StoreJson.write(original);

        assertThat(json).contains("2026-02-01T10:00:00Z");
        Holder read = StoreJson.read(json, Holder.class);
        assertThat(read).isEqualTo(original);
    }
}
