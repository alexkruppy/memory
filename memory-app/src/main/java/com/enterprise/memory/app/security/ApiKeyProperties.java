package com.enterprise.memory.app.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Статические API-ключи для доступа к сервису. Каждый ключ привязывает
 * вызывающего к тенанту и «актору» (для аудита). Настройка:
 * <pre>
 * memory.security.api-keys:
 *   - key: dev-key
 *     tenant: t1
 *     actor: api-dev
 * </pre>
 */
@ConfigurationProperties(prefix = "memory.security")
public record ApiKeyProperties(List<ApiKeyEntry> apiKeys) {

    public ApiKeyProperties {
        apiKeys = apiKeys == null ? List.of() : List.copyOf(apiKeys);
    }

    public record ApiKeyEntry(String key, String tenant, String actor) {
    }

    /** Контекст вызова, полученный из ключа. */
    public record Principal(String tenantId, String actor) {
    }

    public Map<String, ApiKeyEntry> byKey() {
        Map<String, ApiKeyEntry> map = new LinkedHashMap<>();
        for (ApiKeyEntry entry : apiKeys) {
            if (entry.key() != null && !entry.key().isBlank()) {
                map.put(entry.key(), entry);
            }
        }
        return Map.copyOf(map);
    }

    public Principal principalFor(String key) {
        ApiKeyEntry entry = byKey().get(key);
        return entry == null ? null
                : new Principal(entry.tenant() == null ? "unknown" : entry.tenant(),
                entry.actor() == null ? "api" : entry.actor());
    }
}