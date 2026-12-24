package com.enterprise.memory.app.auth;

import com.enterprise.memory.domain.error.MemoryException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Минимальная реализация JWT (HS256) без внешних зависимостей: подпись HMAC-SHA256,
 * сравнение подписи — в постоянном времени. Используется для токенов веб-интерфейса.
 */
public class JwtService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String HEADER = ENCODER.encodeToString(
            "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secret;
    private final long ttlSeconds;

    public JwtService(String secret, long ttlSeconds) {
        if (secret == null || secret.strip().length() < 16) {
            throw new MemoryException("JWT_SECRET_WEAK",
                    "memory.auth.jwt-secret слишком короткий: задайте не менее 16 символов (JWT_SECRET).");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds <= 0 ? 43200 : ttlSeconds;
    }

    public long ttlSeconds() {
        return ttlSeconds;
    }

    /** Утверждения токена. */
    public record Claims(String subject, String tenant, String role, Instant expiresAt) {
    }

    public String issue(String subject, String tenant, String role) {
        Instant now = Instant.now();
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("sub", subject);
        payload.put("tenant", tenant);
        payload.put("role", role == null ? User.ROLE_USER : role);
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", now.plusSeconds(ttlSeconds).getEpochSecond());
        String body = ENCODER.encodeToString(writeBytes(payload));
        String signingInput = HEADER + "." + body;
        return signingInput + "." + ENCODER.encodeToString(hmac(signingInput));
    }

    public Optional<Claims> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        byte[] expected = hmac(parts[0] + "." + parts[1]);
        byte[] actual;
        try {
            actual = DECODER.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(expected, actual)) {
            return Optional.empty();
        }
        try {
            JsonNode node = MAPPER.readTree(DECODER.decode(parts[1]));
            long exp = node.path("exp").asLong(0);
            if (exp <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }
            String subject = node.path("sub").asText(null);
            if (subject == null || subject.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new Claims(subject, node.path("tenant").asText("unknown"),
                    node.path("role").asText(User.ROLE_USER), Instant.ofEpochSecond(exp)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private byte[] hmac(String signingInput) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new MemoryException("JWT_SIGNING_FAILED", "Не удалось подписать токен", e);
        }
    }

    private static byte[] writeBytes(JsonNode node) {
        try {
            return MAPPER.writeValueAsBytes(node);
        } catch (Exception e) {
            throw new MemoryException("JWT_SIGNING_FAILED", "Не удалось собрать токен", e);
        }
    }
}
