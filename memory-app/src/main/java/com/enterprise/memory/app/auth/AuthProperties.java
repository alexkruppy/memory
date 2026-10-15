package com.enterprise.memory.app.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Настройки аутентификации фронтенда.
 * <pre>
 * memory.auth.jwt-secret: ...
 * memory.auth.jwt-ttl-minutes: 720
 * memory.auth.bootstrap.username: admin
 * memory.auth.bootstrap.password: admin123
 * memory.auth.bootstrap.tenant: prod-tenant
 * </pre>
 */
@ConfigurationProperties(prefix = "memory.auth")
public record AuthProperties(
        String jwtSecret,
        Long jwtTtlMinutes,
        Bootstrap bootstrap) {

    public record Bootstrap(String username, String password, String tenant, String displayName) {
    }

    public AuthProperties {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            jwtSecret = "change-me-in-production-please-32-bytes-minimum";
        }
        jwtTtlMinutes = jwtTtlMinutes == null || jwtTtlMinutes <= 0 ? 720L : jwtTtlMinutes;
        bootstrap = bootstrap == null ? new Bootstrap("admin", "admin123", "t1", "Администратор") : bootstrap;
    }

    public Bootstrap safeBootstrap() {
        return new Bootstrap(
                valueOrDefault(bootstrap.username(), "admin"),
                valueOrDefault(bootstrap.password(), "admin123"),
                valueOrDefault(bootstrap.tenant(), "t1"),
                valueOrDefault(bootstrap.displayName(), "Администратор"));
    }

    private static String valueOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
