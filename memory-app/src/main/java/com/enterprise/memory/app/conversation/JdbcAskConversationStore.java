package com.enterprise.memory.app.conversation;

import com.enterprise.memory.domain.support.Ids;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** JDBC-хранилище лент диалогов (PostgreSQL / H2). */
public class JdbcAskConversationStore implements AskConversationStore {

    private final JdbcTemplate jdbc;
    private final AtomicLong lastMicros = new AtomicLong();

    public JdbcAskConversationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Message> recent(String tenantId, String actor, String mode, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_STORED_MESSAGES));
        List<Message> newestFirst = jdbc.query(
                "SELECT role, content FROM memory_ask_message "
                        + "WHERE tenant_id = ? AND actor = ? AND mode = ? "
                        + "ORDER BY created_at DESC, message_id DESC LIMIT ?",
                (rs, rowNum) -> new Message(rs.getString("role"), rs.getString("content")),
                tenantId, actor, mode, safeLimit);
        List<Message> result = new ArrayList<>(newestFirst);
        Collections.reverse(result);
        return List.copyOf(result);
    }

    @Override
    @Transactional
    public void append(String tenantId, String actor, String mode, String role, String content) {
        insert(tenantId, actor, mode, role, content);
        trim(tenantId, actor, mode);
    }

    @Override
    @Transactional
    public void replace(String tenantId, String actor, String mode, List<Message> messages) {
        jdbc.update("DELETE FROM memory_ask_message WHERE tenant_id = ? AND actor = ? AND mode = ?",
                tenantId, actor, mode);
        if (messages == null || messages.isEmpty()) {
            return;
        }
        int from = Math.max(0, messages.size() - MAX_STORED_MESSAGES);
        for (Message message : messages.subList(from, messages.size())) {
            insert(tenantId, actor, mode, message.role(), message.content());
        }
    }

    @Override
    public int clear(String tenantId, String actor, String mode) {
        return jdbc.update("DELETE FROM memory_ask_message WHERE tenant_id = ? AND actor = ? AND mode = ?",
                tenantId, actor, mode);
    }

    private void insert(String tenantId, String actor, String mode, String role, String content) {
        jdbc.update("INSERT INTO memory_ask_message "
                        + "(message_id, tenant_id, actor, mode, role, content, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                Ids.random(), tenantId, actor, mode, role, content, Timestamp.from(nextTimestamp()));
    }

    private void trim(String tenantId, String actor, String mode) {
        List<String> ids = jdbc.queryForList(
                "SELECT message_id FROM memory_ask_message "
                        + "WHERE tenant_id = ? AND actor = ? AND mode = ? "
                        + "ORDER BY created_at DESC, message_id DESC",
                String.class, tenantId, actor, mode);
        for (int i = MAX_STORED_MESSAGES; i < ids.size(); i++) {
            jdbc.update("DELETE FROM memory_ask_message WHERE message_id = ?", ids.get(i));
        }
    }

    /**
     * Гарантирует строго возрастающие метки времени в пределах процесса, чтобы
     * порядок реплик не зависел от разрешения часов БД и совпадения миллисекунд.
     */
    private Instant nextTimestamp() {
        Instant now = Instant.now();
        long nowMicros = now.getEpochSecond() * 1_000_000L + now.getNano() / 1_000L;
        long micros;
        while (true) {
            long previous = lastMicros.get();
            micros = Math.max(nowMicros, previous + 1);
            if (lastMicros.compareAndSet(previous, micros)) {
                break;
            }
        }
        return Instant.ofEpochSecond(micros / 1_000_000L, (micros % 1_000_000L) * 1_000L);
    }
}
