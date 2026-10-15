package com.enterprise.memory.app.security;

import java.util.List;

/**
 * Единый список публичных путей (без аутентификации): веб-интерфейс, страница входа,
 * health/info и документация OpenAPI. Используется и Spring Security, и фильтрами.
 */
public final class PublicPaths {

    private static final List<String> PATTERNS = List.of(
            "/",
            "/index.html",
            "/favicon.ico",
            "/login",
            "/api/v1/auth/login",
            "/actuator/health",
            "/actuator/info",
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/css/**",
            "/js/**",
            "/assets/**",
            "/error");

    private static final List<String> PREFIXES = List.of(
            "/actuator/health",
            "/actuator/info",
            "/v3/api-docs",
            "/swagger-ui",
            "/css/",
            "/js/",
            "/assets/");

    private static final List<String> EXACT = List.of(
            "/", "/index.html", "/favicon.ico", "/login", "/api/v1/auth/login", "/error");

    private PublicPaths() {
    }

    /** Пути для {@code requestMatchers(...)} Spring Security. */
    public static String[] patterns() {
        return PATTERNS.toArray(new String[0]);
    }

    /** Проверка «путь не требует аутентификации». */
    public static boolean isPublic(String path) {
        if (path == null) {
            return false;
        }
        return EXACT.contains(path) || PREFIXES.stream().anyMatch(path::startsWith);
    }
}
