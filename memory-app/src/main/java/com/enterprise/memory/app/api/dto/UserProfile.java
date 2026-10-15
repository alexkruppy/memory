package com.enterprise.memory.app.api.dto;

/** Профиль текущего пользователя (без пароля). */
public record UserProfile(
        String username,
        String displayName,
        String tenant,
        String role) {
}
