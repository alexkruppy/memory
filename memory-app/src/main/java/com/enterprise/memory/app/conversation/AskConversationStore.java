package com.enterprise.memory.app.conversation;

import java.util.List;

/**
 * Хранилище контекста диалогов страницы «Ответы». Лента всегда принадлежит
 * конкретному тенанту, пользователю (actor) и режиму: {@code free} или
 * {@code memory}, поэтому режимы не пересекаются.
 */
public interface AskConversationStore {

    /** Сколько последних реплик храним на одну ленту (12 пар вопрос-ответ). */
    int MAX_STORED_MESSAGES = 24;

    /** Последние реплики ленты в хронологическом порядке (от старых к новым). */
    List<Message> recent(String tenantId, String actor, String mode, int limit);

    /** Добавить одну реплику в конец ленты, подрезав слишком старые. */
    void append(String tenantId, String actor, String mode, String role, String content);

    /** Полностью заменить ленту (используется при явной передаче истории клиентом). */
    void replace(String tenantId, String actor, String mode, List<Message> messages);

    /** Очистить ленту режима. Возвращает количество удалённых реплик. */
    int clear(String tenantId, String actor, String mode);

    /** Одна сохранённая реплика диалога. */
    record Message(String role, String content) {
    }
}
