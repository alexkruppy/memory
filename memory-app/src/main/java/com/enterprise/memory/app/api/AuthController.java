package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.LoginRequest;
import com.enterprise.memory.app.api.dto.LoginResponse;
import com.enterprise.memory.app.api.dto.UserProfile;
import com.enterprise.memory.app.auth.AuthService;
import com.enterprise.memory.app.support.AuditService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Аутентификация веб-интерфейса: вход по логину/паролю и выдача JWT. */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService auth;
    private final AuditService audit;

    public AuthController(AuthService auth, AuditService audit) {
        this.auth = auth;
        this.audit = audit;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        LoginResponse response = auth.login(request.username(), request.password());
        audit.record("AUTH_LOGIN", "user", request.username(), "SUCCESS", Map.of("tenant", response.user().tenant()));
        return response;
    }

    @GetMapping("/me")
    public UserProfile me(Authentication authentication) {
        return auth.profile(authentication.getName());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        // Токен stateless: клиент просто удаляет его у себя.
        return ResponseEntity.noContent().build();
    }
}
