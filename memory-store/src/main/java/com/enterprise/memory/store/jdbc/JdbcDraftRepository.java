package com.enterprise.memory.store.jdbc;

import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.port.DraftRepository;
import com.enterprise.memory.store.json.StoreJson;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/** Реляционная реализация хранилища черновиков договоров. */
public class JdbcDraftRepository implements DraftRepository {

    private final JdbcTemplate jdbc;

    public JdbcDraftRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(String tenantId, String draftId, ContractDraft draft) {
        jdbc.update("""
                        INSERT INTO memory_draft (draft_id, tenant_id, title, payload, created_at)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (draft_id) DO UPDATE SET
                            title = EXCLUDED.title, payload = EXCLUDED.payload
                        """,
                draftId, tenantId, draft.title(), StoreJson.write(draft),
                OffsetDateTime.ofInstant(draft.generatedAt(), ZoneOffset.UTC));
    }

    @Override
    public Optional<ContractDraft> find(String tenantId, String draftId) {
        List<ContractDraft> rows = jdbc.query(
                "SELECT payload FROM memory_draft WHERE tenant_id = ? AND draft_id = ?",
                (rs, rowNum) -> StoreJson.read(rs.getString("payload"), ContractDraft.class),
                tenantId, draftId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<ContractDraft> findAll(String tenantId, int limit) {
        return jdbc.query(
                "SELECT payload FROM memory_draft WHERE tenant_id = ? ORDER BY created_at DESC LIMIT ?",
                (rs, rowNum) -> StoreJson.read(rs.getString("payload"), ContractDraft.class),
                tenantId, limit);
    }
}