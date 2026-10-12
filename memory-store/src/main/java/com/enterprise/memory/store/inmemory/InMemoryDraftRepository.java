package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.port.DraftRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory хранилище черновиков договоров. */
public class InMemoryDraftRepository implements DraftRepository {

    private final Map<String, Map<String, ContractDraft>> byTenant = new ConcurrentHashMap<>();

    @Override
    public void save(String tenantId, String draftId, ContractDraft draft) {
        byTenant.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>()).put(draftId, draft);
    }

    @Override
    public Optional<ContractDraft> find(String tenantId, String draftId) {
        Map<String, ContractDraft> bucket = byTenant.get(tenantId);
        return bucket == null ? Optional.empty() : Optional.ofNullable(bucket.get(draftId));
    }

    @Override
    public List<ContractDraft> findAll(String tenantId, int limit) {
        Map<String, ContractDraft> bucket = byTenant.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<ContractDraft> list = new ArrayList<>(bucket.values());
        list.sort(Comparator.comparing(ContractDraft::generatedAt).reversed());
        int size = Math.min(limit <= 0 ? 20 : limit, list.size());
        return List.copyOf(list.subList(0, size));
    }
}