package com.enterprise.memory.app.auth;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Конфигурация хранилища пользователей и хеширования паролей. */
@Configuration
public class UserConfiguration {

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "memory", matchIfMissing = true)
    public UserStore inMemoryUserStore() {
        return new InMemoryUserStore();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "postgres")
    public UserStore jdbcUserStore(JdbcTemplate jdbcTemplate) {
        return new JdbcUserStore(jdbcTemplate);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
