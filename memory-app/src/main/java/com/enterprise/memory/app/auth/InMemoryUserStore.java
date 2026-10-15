package com.enterprise.memory.app.auth;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** In-memory хранилище пользователей (локальный режим без БД). */
public class InMemoryUserStore implements UserStore {

    private final ConcurrentMap<String, User> byUsername = new ConcurrentHashMap<>();

    @Override
    public Optional<User> findByUsername(String username) {
        return username == null ? Optional.empty() : Optional.ofNullable(byUsername.get(username));
    }

    @Override
    public Optional<User> findById(String userId) {
        return byUsername.values().stream().filter(u -> u.userId().equals(userId)).findFirst();
    }

    @Override
    public void save(User user) {
        byUsername.put(user.username(), user);
    }

    @Override
    public long count() {
        return byUsername.size();
    }
}
