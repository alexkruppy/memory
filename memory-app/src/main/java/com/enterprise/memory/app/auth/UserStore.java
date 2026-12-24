package com.enterprise.memory.app.auth;

import java.util.Optional;

/** Хранилище пользователей. Реализации: in-memory (по умолчанию) и JDBC (PostgreSQL). */
public interface UserStore {

    Optional<User> findByUsername(String username);

    Optional<User> findById(String userId);

    void save(User user);

    long count();
}
