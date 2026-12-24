package com.enterprise.memory.domain.port;

import com.enterprise.memory.domain.model.NormalizedContent;

import java.util.List;
import java.util.Optional;

/** Хранилище нормализованного контента (тексты, документы, расшифровки аудио). */
public interface ContentRepository {

    void save(NormalizedContent content);

    Optional<NormalizedContent> find(String tenantId, String contentId);

    List<NormalizedContent> findAll(String tenantId, int limit);

    /** Текстовый поиск для гибридного ранжирования (реализуется через SQL ILIKE/FTS). */
    List<NormalizedContent> searchText(String tenantId, String query, int limit);

    long count(String tenantId);
}
