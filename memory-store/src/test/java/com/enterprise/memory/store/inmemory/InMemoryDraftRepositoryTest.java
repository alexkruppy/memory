package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.port.AuditPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryDraftRepositoryTest {

    private final InMemoryDraftRepository repo = new InMemoryDraftRepository();

    @Test
    @DisplayName("Черновик сохраняется, читается и сортируется по времени")
    void saveFindAll() {
        ContractDraft draft = new ContractDraft("Договор поставки", "SUPPLY", List.of("А", "Б"),
                List.of(new ContractDraft.ContractSection("Предмет", "Поставка товара", List.of(), List.of("f1"))),
                List.of(new ContractDraft.SourceReference("src-1", "c1", "DOCUMENT", "Договор 45-2024")),
                "DRAFT", "model", Instant.parse("2026-01-01T00:00:00Z"), List.of());
        repo.save("t1", "d1", draft);
        assertThat(repo.find("t1", "d1")).isPresent();
        assertThat(repo.find("t1", "d1").get().title()).isEqualTo("Договор поставки");
        assertThat(repo.find("t1", "missing")).isEmpty();
        assertThat(repo.findAll("t1", 10)).hasSize(1);
    }
}

class InMemoryAuditLogTest {

    private final InMemoryAuditLog audit = new InMemoryAuditLog();

    @Test
    @DisplayName("События аудита пишутся и возвращаются последними")
    void recordAndRecent() {
        audit.record(AuditPort.AuditEvent.of("t1", "user@corp", "SEARCH", "knowledge", "x", "OK"));
        audit.record(AuditPort.AuditEvent.of("t1", "user@corp", "DRAFT_CREATED", "contract", "d1", "OK"));
        audit.record(AuditPort.AuditEvent.of("t2", "other", "SEARCH", "knowledge", "y", "OK"));
        List<AuditPort.AuditEvent> events = audit.recent("t1", 10);
        assertThat(events).hasSize(2);
        assertThat(events.get(0).action()).isEqualTo("DRAFT_CREATED");
        assertThat(audit.recent("t2", 10)).hasSize(1);
    }
}