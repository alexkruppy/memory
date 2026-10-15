package com.enterprise.memory.app.auth;

import com.enterprise.memory.domain.error.MemoryException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Юнит-тесты минимальной реализации JWT (HS256). */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789abcdef";

    @Test
    @DisplayName("Выданный токен успешно проверяется и содержит тенант и роль")
    void issueAndVerify() {
        JwtService jwt = new JwtService(SECRET, 3600);

        String token = jwt.issue("alice", "prod-tenant", User.ROLE_ADMIN);
        Optional<JwtService.Claims> claims = jwt.verify(token);

        assertThat(claims).isPresent();
        assertThat(claims.get().subject()).isEqualTo("alice");
        assertThat(claims.get().tenant()).isEqualTo("prod-tenant");
        assertThat(claims.get().role()).isEqualTo(User.ROLE_ADMIN);
    }

    @Test
    @DisplayName("Подделанная подпись не проходит проверку")
    void tamperedSignatureRejected() {
        JwtService jwt = new JwtService(SECRET, 3600);
        String token = jwt.issue("alice", "t1", User.ROLE_USER);

        String tampered = token.substring(0, token.length() - 3) + "abc";
        assertThat(jwt.verify(tampered)).isEmpty();
    }

    @Test
    @DisplayName("Токен, подписанный другим секретом, отклоняется")
    void foreignSecretRejected() {
        JwtService issuer = new JwtService(SECRET, 3600);
        JwtService verifier = new JwtService("another-secret-0123456789abcdef", 3600);

        assertThat(verifier.verify(issuer.issue("bob", "t1", User.ROLE_USER))).isEmpty();
    }

    @Test
    @DisplayName("Мусорный токен отклоняется без исключений")
    void malformedRejected() {
        JwtService jwt = new JwtService(SECRET, 3600);
        assertThat(jwt.verify("not-a-jwt")).isEmpty();
        assertThat(jwt.verify("")).isEmpty();
        assertThat(jwt.verify(null)).isEmpty();
    }

    @Test
    @DisplayName("Слишком короткий секрет отклоняется на старте")
    void weakSecretRejected() {
        assertThatThrownBy(() -> new JwtService("short", 3600))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("jwt-secret");
    }
}
