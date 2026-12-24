package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.dto.ContractDraft;

import java.util.List;
import java.util.Optional;

/** Хранилище черновиков договоров. */
public interface DraftRepository {

    void save(String tenantId, String draftId, ContractDraft draft);

    Optional<ContractDraft> find(String tenantId, String draftId);

    List<ContractDraft> findAll(String tenantId, int limit);
}
