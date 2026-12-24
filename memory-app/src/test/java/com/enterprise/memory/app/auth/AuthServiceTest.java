package com.enterprise.memory.app.auth;

import com.enterprise.memory.app.api.dto.LoginResponse;
import com.enterprise.memory.domain.error.MemoryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Юнит-тесты аутентификации: bootstrap администратора, вход, отказ при неверном пароле. */
class AuthServiceTest {

    private UserStore store;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        store = new InMemoryUserStore();
        PasswordEncoder encoder = new BCryptPasswordEncoder();
        JwtService jwt = new JwtService("unit-test-secret-0123456789abcdef", 3600);
        AuthProperties properties = new AuthProperties("unit-test-secret-0123456789abcdef", 720L,
                new AuthProperties.Bootstrap("admin", "s3cret-pass", "prod-tenant", "Администратор"));
        auth = new AuthService(store, encoder, jwt, properties);
    }

    @Test
    @DisplayName("Первый вход создаёт администратора из настроек")
    void bootstrapCreatesAdmin() {
        auth.bootstrapAdmin();

        assertThat(store.count()).isEqualTo(1);
        assertThat(store.findByUsername("admin")).isPresent();
        assertThat(store.findByUsername("admin").get().passwordHash()).isNotEqualTo("s3cret-pass");
    }

    @Test
    @DisplayName("Bootstrap идемпотентен: повторный вызов не создаёт второго пользователя")
    void bootstrapIsIdempotent() {
        auth.bootstrapAdmin();
        auth.bootstrapAdmin();
        assertThat(store.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Вход возвращает токен и профиль с тенантом")
    void loginReturnsTokenAndProfile() {
        auth.bootstrapAdmin();

        LoginResponse response = auth.login("admin", "s3cret-pass");

        assertThat(response.token()).isNotBlank();
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.user().username()).isEqualTo("admin");
        assertThat(response.user().tenant()).isEqualTo("prod-tenant");
        assertThat(response.user().role()).isEqualTo(User.ROLE_ADMIN);
    }

    @Test
    @DisplayName("Неверный пароль отклоняется с INVALID_CREDENTIALS")
    void wrongPasswordRejected() {
        auth.bootstrapAdmin();

        assertThatThrownBy(() -> auth.login("admin", "wrong"))
                .isInstanceOf(MemoryException.class)
                .extracting("code").isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    @DisplayName("Неизвестный пользователь отклоняется")
    void unknownUserRejected() {
        auth.bootstrapAdmin();

        assertThatThrownBy(() -> auth.login("ghost", "whatever"))
                .isInstanceOf(MemoryException.class)
                .extracting("code").isEqualTo("INVALID_CREDENTIALS");
    }
}
