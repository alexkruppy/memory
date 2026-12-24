package com.enterprise.memory.app.conversation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Выбор хранилища контекста диалогов по режиму memory.store.mode. */
@Configuration
public class AskConversationConfiguration {

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "memory", matchIfMissing = true)
    public AskConversationStore inMemoryAskConversationStore() {
        return new InMemoryAskConversationStore();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "postgres")
    public AskConversationStore jdbcAskConversationStore(JdbcTemplate jdbcTemplate) {
        return new JdbcAskConversationStore(jdbcTemplate);
    }
}
