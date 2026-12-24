package com.enterprise.memory.app.security;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Аутентификация по API-ключу. Ключ принимается из заголовка {@code X-API-Key}
 * либо (для WebSocket-хендшейка) из query-параметра {@code api_key}.
 * Для публичных эндпоинтов (SPA, вход, health, OpenAPI) фильтр пропускается.
 * Если запрос уже аутентифицирован по JWT — фильтр не вмешивается.
 */
public class ApiKeyFilter extends OncePerRequestFilter {

    private final ApiKeyProperties properties;

    public ApiKeyFilter(ApiKeyProperties properties) {
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return PublicPaths.isPublic(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }
        String apiKey = request.getHeader("X-API-Key");
        if (apiKey == null || apiKey.isBlank()) {
            apiKey = request.getParameter("api_key");
        }
        if (apiKey == null || apiKey.isBlank()) {
            reject(response, "Отсутствует аутентификация: войдите в систему или передайте заголовок X-API-Key");
            return;
        }
        ApiKeyProperties.Principal principal = properties.principalFor(apiKey);
        if (principal == null) {
            reject(response, "Неизвестный API-ключ");
            return;
        }
        TenantContext.set(principal);
        var authentication = new UsernamePasswordAuthenticationToken(
                principal.actor(), apiKey, List.of(new SimpleGrantedAuthority("ROLE_API")));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private static void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"code\":\"UNAUTHORIZED\",\"message\":\"" + message + "\"}");
    }
}
