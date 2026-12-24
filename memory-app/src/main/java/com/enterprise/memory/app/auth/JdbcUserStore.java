package com.enterprise.memory.app.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** JDBC-хранилище пользователей (PostgreSQL / H2). */
public class JdbcUserStore implements UserStore {

    private static final String COLUMNS =
            "user_id, username, password_hash, tenant_id, display_name, role, enabled, created_at";

    private static final RowMapper<User> MAPPER = JdbcUserStore::map;

    private final JdbcTemplate jdbc;

    public JdbcUserStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<User> findByUsername(String username) {
        if (username == null) {
            return Optional.empty();
        }
        List<User> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM memory_user WHERE username = ?", MAPPER, username);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<User> findById(String userId) {
        List<User> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM memory_user WHERE user_id = ?", MAPPER, userId);
        return rows.stream().findFirst();
    }

    @Override
    public void save(User user) {
        int updated = jdbc.update(
                "UPDATE memory_user SET password_hash = ?, tenant_id = ?, display_name = ?, role = ?, enabled = ? "
                        + "WHERE user_id = ?",
                user.passwordHash(), user.tenantId(), user.displayName(), user.role(), user.enabled(), user.userId());
        if (updated == 0) {
            jdbc.update("INSERT INTO memory_user (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    user.userId(), user.username(), user.passwordHash(), user.tenantId(), user.displayName(),
                    user.role(), user.enabled(), Timestamp.from(user.createdAt()));
        }
    }

    @Override
    public long count() {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM memory_user", Long.class);
        return value == null ? 0 : value;
    }

    private static User map(ResultSet rs, int rowNum) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        Instant createdAt = created == null ? Instant.now() : created.toInstant();
        return new User(rs.getString("user_id"), rs.getString("username"), rs.getString("password_hash"),
                rs.getString("tenant_id"), rs.getString("display_name"), rs.getString("role"),
                rs.getBoolean("enabled"), createdAt);
    }
}
