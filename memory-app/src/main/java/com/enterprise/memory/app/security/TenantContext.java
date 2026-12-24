package com.enterprise.memory.app.security;

/**
 * Держатель контекста текущего вызова (тенант и актор). Заполняется
 * {@link ApiKeyFilter} на весь жизненный цикл запроса и очищается в finally.
 * Именно из-за этого класса сервисы никогда не получают tenantId от клиента —
 * он всегда берётся из доверенного API-ключа.
 */
public final class TenantContext {

    private static final ThreadLocal<ApiKeyProperties.Principal> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(ApiKeyProperties.Principal principal) {
        CURRENT.set(principal);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static String tenantId() {
        ApiKeyProperties.Principal principal = CURRENT.get();
        return principal == null ? null : principal.tenantId();
    }

    public static String actor() {
        ApiKeyProperties.Principal principal = CURRENT.get();
        return principal == null ? null : principal.actor();
    }

    public static ApiKeyProperties.Principal current() {
        return CURRENT.get();
    }
}