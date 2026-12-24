package com.enterprise.memory.knowledge.config;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.knowledge.KnowledgeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Конфигурация сервиса знаний. Обязательные порты предоставляются модулями store и ai;
 * если какой-то порт отсутствует в контексте, приложение не стартует — это требование
 * осознанное: знания не могут сохраняться без хранилища и эмбеддингов.
 */
@Configuration
public class KnowledgeConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public KnowledgeService knowledgeService(AiInterpreter interpreter,
                                             ObjectProvider<KnowledgeRepository> knowledge,
                                             GraphPort graph,
                                             VectorIndexPort vectors,
                                             EmbeddingPort embeddings) {
        KnowledgeRepository repo = knowledge.getIfAvailable();
        if (repo == null) {
            throw new IllegalStateException(
                    "KnowledgeRepository не сконфигурирован; проверьте memory.store.mode (memory|postgres)");
        }
        return new KnowledgeService(interpreter, repo, graph, vectors, embeddings);
    }
}