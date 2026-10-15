package com.enterprise.memory.app.auth;

import java.time.Instant;

/**
 * Пользователь фронтенд-приложения. Пароль хранится хешем (BCrypt).
 * Тенант определяет, к каким данным пользователь имеет доступ.
 */
public record User(
        String userId,
        String username,
        String passwordHash,
        String tenantId,
        String displayName,
        String role,
        boolean enabled,
        Instant createdAt) {

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ADMIN = "ADMIN";
}
