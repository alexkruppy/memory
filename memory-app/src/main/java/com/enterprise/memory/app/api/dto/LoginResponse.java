package com.enterprise.memory.app.api.dto;

import java.time.Instant;

/** Ответ на успешный вход: токен и профиль. */
public record LoginResponse(
        String token,
        String tokenType,
        Instant expiresAt,
        UserProfile user) {
}
