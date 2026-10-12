package com.enterprise.memory.app.ws;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Регистрация голосового WebSocket-канала. */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final VoiceWebSocketHandler voiceHandler;

    public WebSocketConfig(VoiceWebSocketHandler voiceHandler) {
        this.voiceHandler = voiceHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(voiceHandler, "/ws/voice")
                .addInterceptors(new TenantHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
    }

    @Bean
    public TenantHandshakeInterceptor tenantHandshakeInterceptor() {
        return new TenantHandshakeInterceptor();
    }
}