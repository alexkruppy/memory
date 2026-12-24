package com.enterprise.memory.app.conversation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcAskConversationStoreTest {

    private JdbcAskConversationStore store;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl("jdbc:h2:mem:ask_history_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE memory_ask_message (
                    message_id VARCHAR(64)   NOT NULL PRIMARY KEY,
                    tenant_id  VARCHAR(64)   NOT NULL,
                    actor      VARCHAR(128)  NOT NULL,
                    mode       VARCHAR(16)   NOT NULL,
                    role       VARCHAR(16)   NOT NULL,
                    content    VARCHAR(4000) NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL
                )
                """);
        store = new JdbcAskConversationStore(jdbc);
    }

    @Test
    @DisplayName("JDBC-лента хранит порядок, лимит, режимы и пользователей раздельно")
    void persistsOrderLimitAndScopes() {
        for (int i = 1; i <= 30; i++) {
            store.append("t1", "alice", "free", i % 2 == 0 ? "assistant" : "user", "msg-" + i);
        }
        store.append("t1", "alice", "memory", "user", "memory-question");
        store.append("t1", "bob", "free", "user", "bob-question");

        List<AskConversationStore.Message> free = store.recent("t1", "alice", "free", 100);
        assertThat(free).hasSize(AskConversationStore.MAX_STORED_MESSAGES);
        assertThat(free.get(0).content()).isEqualTo("msg-7");
        assertThat(free.get(free.size() - 1).content()).isEqualTo("msg-30");

        assertThat(store.recent("t1", "alice", "memory", 10))
                .extracting(AskConversationStore.Message::content)
                .containsExactly("memory-question");
        assertThat(store.recent("t1", "bob", "free", 10))
                .extracting(AskConversationStore.Message::content)
                .containsExactly("bob-question");
    }

    @Test
    @DisplayName("JDBC-лента поддерживает замену и очистку только выбранного режима")
    void replaceAndClearOnlySelectedMode() {
        List<AskConversationStore.Message> replacement = new ArrayList<>();
        replacement.add(new AskConversationStore.Message("user", "вопрос 1"));
        replacement.add(new AskConversationStore.Message("assistant", "ответ 1"));
        replacement.add(new AskConversationStore.Message("user", "вопрос 2"));
        replacement.add(new AskConversationStore.Message("assistant", "ответ 2"));
        store.replace("t1", "alice", "free", replacement);
        store.append("t1", "alice", "memory", "user", "по памяти");

        assertThat(store.recent("t1", "alice", "free", 10))
                .extracting(AskConversationStore.Message::content)
                .containsExactly("вопрос 1", "ответ 1", "вопрос 2", "ответ 2");

        assertThat(store.clear("t1", "alice", "free")).isEqualTo(4);
        assertThat(store.recent("t1", "alice", "free", 10)).isEmpty();
        assertThat(store.recent("t1", "alice", "memory", 10))
                .extracting(AskConversationStore.Message::content)
                .containsExactly("по памяти");
    }
}
