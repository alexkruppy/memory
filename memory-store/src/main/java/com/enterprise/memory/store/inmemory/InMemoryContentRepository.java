package com.enterprise.memory.store.inmemory;

import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.support.TextSupport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory хранилище нормализованного контента: потокобезопасное, с детерминированным
 * текстовым поиском по токенам. Используется в локальном режиме без внешней БД.
 */
public class InMemoryContentRepository implements ContentRepository {

    private final Map<String, Map<String, NormalizedContent>> byTenant = new ConcurrentHashMap<>();

    @Override
    public void save(NormalizedContent content) {
        Map<String, NormalizedContent> bucket = byTenant.computeIfAbsent(content.tenantId(), k -> new ConcurrentHashMap<>());
        bucket.put(content.contentId(), content);
    }

    @Override
    public Optional<NormalizedContent> find(String tenantId, String contentId) {
        Map<String, NormalizedContent> bucket = byTenant.get(tenantId);
        return bucket == null ? Optional.empty() : Optional.ofNullable(bucket.get(contentId));
    }

    @Override
    public List<NormalizedContent> findAll(String tenantId, int limit) {
        return sorted(tenantId, limit, List.of());
    }

    @Override
    public List<NormalizedContent> searchText(String tenantId, String query, int limit) {
        return sorted(tenantId, limit, terms(query));
    }

    @Override
    public long count(String tenantId) {
        Map<String, NormalizedContent> bucket = byTenant.get(tenantId);
        return bucket == null ? 0 : bucket.size();
    }

    private List<NormalizedContent> sorted(String tenantId, int limit, List<String> requiredTokens) {
        Map<String, NormalizedContent> bucket = byTenant.get(tenantId);
        if (bucket == null) {
            return List.of();
        }
        List<NormalizedContent> result = new ArrayList<>();
        for (NormalizedContent content : bucket.values()) {
            String haystack = (content.text() == null ? "" : content.text()) + " "
                    + (content.title() == null ? "" : content.title());
            String lower = TextSupport.foldYo(haystack).toLowerCase(java.util.Locale.ROOT);
            if (requiredTokens.isEmpty() || requiredTokens.stream().allMatch(lower::contains)) {
                result.add(content);
            }
        }
        result.sort(Comparator.comparing(NormalizedContent::createdAt).reversed());
        int size = Math.min(limit <= 0 ? 20 : limit, result.size());
        return List.copyOf(result.subList(0, size));
    }

    private static List<String> terms(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return TextSupport.searchTerms(query).stream().limit(6).toList();
    }

    void clear() {
        byTenant.clear();
    }
}