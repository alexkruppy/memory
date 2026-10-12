package com.enterprise.memory.app.ws;

import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * Переносит тенант и актора из контекста запроса (заполнен API-ключом на этапе
 * хендшейка) в атрибуты WebSocket-сессии.
 */
public class TenantHandshakeInterceptor implements HandshakeInterceptor {

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        attributes.put("tenantId", com.enterprise.memory.app.security.TenantContext.tenantId());
        attributes.put("actor", com.enterprise.memory.app.security.TenantContext.actor());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}