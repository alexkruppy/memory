package com.enterprise.memory.app.service;

import com.enterprise.memory.app.api.dto.AskHistoryResponse;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.app.conversation.AskConversationStore;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.LlmPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Сохраняемые контексты диалогов страницы «Ответы».
 *
 * <p>У каждого режима своя независимая лента: {@code memory} — обычный поиск по
 * памяти (даже если приветствие внутри него автоматически отвечает в свободном
 * стиле), {@code free} — явно включённый свободный стиль. Ленты привязаны к
 * тенанту и пользователю, поэтому не пересекаются между режимами и аккаунтами.</p>
 */
@Service
public class AskConversationService {

    public static final String MODE_FREE = "free";
    public static final String MODE_MEMORY = "memory";

    private static final Logger log = LoggerFactory.getLogger(AskConversationService.class);
    private static final int MAX_MESSAGE_CHARS = 4000;

    private final AskService askService;
    private final AskConversationStore store;

    public AskConversationService(AskService askService, AskConversationStore store) {
        this.askService = askService;
        this.store = store;
    }

    /** Режим выбирается по переключателю клиента: свободный стиль или поиск по памяти. */
    public static String modeFor(boolean freeStyle) {
        return freeStyle ? MODE_FREE : MODE_MEMORY;
    }

    /** Нормализует и проверяет режим из API; по умолчанию — поиск по памяти. */
    public static String normalizeMode(String mode) {
        if (mode == null || mode.isBlank()) {
            return MODE_MEMORY;
        }
        String value = mode.strip().toLowerCase(Locale.ROOT);
        if (!MODE_FREE.equals(value) && !MODE_MEMORY.equals(value)) {
            throw new MemoryException("VALIDATION_FAILED",
                    "Неизвестный режим диалога: " + mode + ". Допустимо: memory или free.");
        }
        return value;
    }

    /**
     * Основной сценарий вопроса: берём контекст только выбранного режима
     * (или явную историю клиента для обратной совместимости), отвечаем и
     * сохраняем пару «вопрос — ответ» в ленту этого же режима.
     */
    public AskResponse ask(String tenantId, String actor, String question, int topK, boolean freeStyle,
                           List<LlmPort.ChatMessage> clientHistory) {
        return ask(tenantId, actor, question, topK, freeStyle, clientHistory, null);
    }

    /**
     * Основной сценарий вопроса с необязательной температурой ответа LLM.
     */
    public AskResponse ask(String tenantId, String actor, String question, int topK, boolean freeStyle,
                           List<LlmPort.ChatMessage> clientHistory, Double temperature) {
        String mode = modeFor(freeStyle);
        List<LlmPort.ChatMessage> supplied = AskService.sanitizeHistory(clientHistory);
        boolean override = !supplied.isEmpty();
        List<LlmPort.ChatMessage> history = override ? supplied : storedHistory(tenantId, actor, mode);

        AskResponse response = askService.ask(tenantId, question, topK, freeStyle, history, temperature);
        boolean saved = saveTurn(tenantId, actor, mode, response, override ? supplied : null);

        Map<String, Object> diagnostics = new LinkedHashMap<>(response.diagnostics());
        diagnostics.put("contextMode", mode);
        diagnostics.put("historySaved", saved);
        return new AskResponse(response.question(), response.answer(), response.model(),
                response.deterministic(), response.citations(), diagnostics);
    }

    /** Лента режима для отображения в интерфейсе (до 24 последних реплик). */
    public AskHistoryResponse history(String tenantId, String actor, String mode) {
        String normalized = normalizeMode(mode);
        List<AskConversationStore.Message> messages =
                store.recent(scopeTenant(tenantId), scopeActor(actor), normalized,
                        AskConversationStore.MAX_STORED_MESSAGES);
        List<AskHistoryResponse.Message> result = messages.stream()
                .map(message -> new AskHistoryResponse.Message(message.role(), message.content()))
                .toList();
        return new AskHistoryResponse(normalized, result);
    }

    /** Очищает контекст только одного режима, не затрагивая второй. */
    public int clear(String tenantId, String actor, String mode) {
        String normalized = normalizeMode(mode);
        return store.clear(scopeTenant(tenantId), scopeActor(actor), normalized);
    }

    private List<LlmPort.ChatMessage> storedHistory(String tenantId, String actor, String mode) {
        List<AskConversationStore.Message> stored = store.recent(scopeTenant(tenantId), scopeActor(actor),
                mode, AskConversationStore.MAX_STORED_MESSAGES);
        List<LlmPort.ChatMessage> history = new ArrayList<>(stored.size());
        for (AskConversationStore.Message message : stored) {
            history.add(new LlmPort.ChatMessage(message.role(), message.content()));
        }
        return AskService.sanitizeHistory(history);
    }

    private boolean saveTurn(String tenantId, String actor, String mode, AskResponse response,
                             List<LlmPort.ChatMessage> overrideHistory) {
        String tenant = scopeTenant(tenantId);
        String owner = scopeActor(actor);
        List<AskConversationStore.Message> messages = new ArrayList<>();
        if (overrideHistory != null) {
            for (LlmPort.ChatMessage message : overrideHistory) {
                messages.add(new AskConversationStore.Message(message.role(),
                        truncate(message.content())));
            }
        }
        String question = truncate(response.question());
        String answer = truncate(response.answer());
        if (!question.isBlank()) {
            messages.add(new AskConversationStore.Message("user", question));
        }
        if (!answer.isBlank()) {
            messages.add(new AskConversationStore.Message("assistant", answer));
        }
        if (messages.isEmpty()) {
            return true;
        }
        try {
            if (overrideHistory != null) {
                store.replace(tenant, owner, mode, messages);
            } else {
                for (AskConversationStore.Message message : messages) {
                    store.append(tenant, owner, mode, message.role(), message.content());
                }
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("Не удалось сохранить контекст диалога (режим {}): {}: {}",
                    mode, e.getClass().getSimpleName(), e.getMessage());
            return false;
        }
    }

    private static String truncate(String value) {
        String text = value == null ? "" : value.strip();
        return text.length() <= MAX_MESSAGE_CHARS ? text : text.substring(0, MAX_MESSAGE_CHARS).stripTrailing();
    }

    private static String scopeTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "unknown" : tenantId;
    }

    private static String scopeActor(String actor) {
        return actor == null || actor.isBlank() ? "anonymous" : actor;
    }
}
