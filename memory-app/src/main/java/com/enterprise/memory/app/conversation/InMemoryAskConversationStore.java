package com.enterprise.memory.app.conversation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory ленты диалогов для локального профиля без PostgreSQL. */
public class InMemoryAskConversationStore implements AskConversationStore {

    private final Map<Scope, Deque<Message>> histories = new ConcurrentHashMap<>();

    @Override
    public List<Message> recent(String tenantId, String actor, String mode, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, MAX_STORED_MESSAGES));
        Deque<Message> deque = histories.get(scope(tenantId, actor, mode));
        if (deque == null) {
            return List.of();
        }
        synchronized (deque) {
            int skip = Math.max(0, deque.size() - safeLimit);
            List<Message> result = new ArrayList<>(Math.min(safeLimit, deque.size()));
            int index = 0;
            for (Message message : deque) {
                if (index++ >= skip) {
                    result.add(message);
                }
            }
            return List.copyOf(result);
        }
    }

    @Override
    public void append(String tenantId, String actor, String mode, String role, String content) {
        Deque<Message> deque = histories.computeIfAbsent(scope(tenantId, actor, mode),
                key -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(new Message(role, content));
            trim(deque);
        }
    }

    @Override
    public void replace(String tenantId, String actor, String mode, List<Message> messages) {
        Scope scope = scope(tenantId, actor, mode);
        if (messages == null || messages.isEmpty()) {
            histories.remove(scope);
            return;
        }
        Deque<Message> replacement = new ArrayDeque<>();
        replacement.addAll(messages);
        trim(replacement);
        histories.put(scope, replacement);
    }

    @Override
    public int clear(String tenantId, String actor, String mode) {
        Deque<Message> removed = histories.remove(scope(tenantId, actor, mode));
        if (removed == null) {
            return 0;
        }
        synchronized (removed) {
            return removed.size();
        }
    }

    private static void trim(Deque<Message> deque) {
        while (deque.size() > MAX_STORED_MESSAGES) {
            deque.removeFirst();
        }
    }

    private static Scope scope(String tenantId, String actor, String mode) {
        return new Scope(tenantId, actor, mode);
    }

    private record Scope(String tenantId, String actor, String mode) {
    }
}
