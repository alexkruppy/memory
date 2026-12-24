package com.enterprise.memory.app.auth;

import com.enterprise.memory.app.security.ApiKeyProperties;
import com.enterprise.memory.app.security.PublicPaths;
import com.enterprise.memory.app.security.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

/**
 * Аутентификация по JWT (заголовок {@code Authorization: Bearer <token>}).
 * Тенант берётся из токена и помещается в {@link TenantContext} — так же, как в
 * {@code ApiKeyFilter}. Некорректный токен отклоняется сразу.
 */
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtService jwt;

    public JwtAuthFilter(JwtService jwt) {
        this.jwt = jwt;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return PublicPaths.isPublic(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            filterChain.doFilter(request, response);
            return;
        }
        String token = header.substring(7).trim();
        Optional<JwtService.Claims> claims = jwt.verify(token);
        if (claims.isEmpty()) {
            reject(response);
            return;
        }
        JwtService.Claims c = claims.get();
        TenantContext.set(new ApiKeyProperties.Principal(c.tenant(), c.subject()));
        var authentication = new UsernamePasswordAuthenticationToken(
                c.subject(), null, List.of(new SimpleGrantedAuthority("ROLE_" + c.role())));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private static void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"code\":\"UNAUTHORIZED\",\"message\":\"Недействительный или истёкший токен\"}");
    }
}
