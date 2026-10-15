package com.enterprise.memory.app.auth;

import com.enterprise.memory.app.api.dto.LoginResponse;
import com.enterprise.memory.app.api.dto.UserProfile;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.support.Ids;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Аутентификация пользователей: проверка пароля (BCrypt) и выдача JWT.
 * При первом запуске создаёт администратора из настроек memory.auth.bootstrap.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserStore users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final AuthProperties properties;

    public AuthService(UserStore users, PasswordEncoder encoder, JwtService jwt, AuthProperties properties) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.properties = properties;
    }

    @PostConstruct
    public void bootstrapAdmin() {
        if (users.count() > 0) {
            return;
        }
        AuthProperties.Bootstrap admin = properties.safeBootstrap();
        User user = new User(
                Ids.deterministic("user", admin.username()),
                admin.username(),
                encoder.encode(admin.password()),
                admin.tenant(),
                admin.displayName(),
                User.ROLE_ADMIN,
                true,
                Instant.now());
        users.save(user);
        log.warn("Создан пользователь по умолчанию '{}' (тенант '{}'). Смените пароль через ADMIN_PASSWORD.",
                admin.username(), admin.tenant());
    }

    public LoginResponse login(String username, String password) {
        User user = users.findByUsername(username)
                .filter(User::enabled)
                .orElseThrow(this::invalidCredentials);
        if (password == null || !encoder.matches(password, user.passwordHash())) {
            throw invalidCredentials();
        }
        String token = jwt.issue(user.username(), user.tenantId(), user.role());
        return new LoginResponse(token, "Bearer", Instant.now().plusSeconds(jwt.ttlSeconds()), toProfile(user));
    }

    public UserProfile profile(String username) {
        return users.findByUsername(username)
                .map(this::toProfile)
                .orElseThrow(() -> new MemoryException("USER_NOT_FOUND", "Пользователь не найден: " + username));
    }

    private UserProfile toProfile(User user) {
        return new UserProfile(user.username(), user.displayName(), user.tenantId(), user.role());
    }

    private MemoryException invalidCredentials() {
        return new MemoryException("INVALID_CREDENTIALS", "Неверный логин или пароль");
    }
}
