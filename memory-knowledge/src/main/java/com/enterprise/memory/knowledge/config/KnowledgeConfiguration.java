package com.enterprise.memory.knowledge.config;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.knowledge.EntityMergeService;
import com.enterprise.memory.knowledge.EntityResolver;
import com.enterprise.memory.knowledge.KnowledgeService;
import com.enterprise.memory.knowledge.ontology.Ontology;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
    public Ontology ontology(@Value("${memory.ontology.path:}") String externalPath) {
        return new Ontology(externalPath);
    }

    @Bean
    @ConditionalOnMissingBean
    public EntityResolver entityResolver(ObjectProvider<KnowledgeRepository> knowledge, Ontology ontology) {
        KnowledgeRepository repo = requireRepository(knowledge);
        return new EntityResolver(repo, ontology);
    }

    @Bean
    @ConditionalOnMissingBean
    public EntityMergeService entityMergeService(ObjectProvider<KnowledgeRepository> knowledge,
                                                 GraphPort graph, VectorIndexPort vectors,
                                                 EmbeddingPort embeddings, Ontology ontology) {
        return new EntityMergeService(requireRepository(knowledge), graph, vectors, embeddings, ontology);
    }

    @Bean
    @ConditionalOnMissingBean
    public KnowledgeService knowledgeService(AiInterpreter interpreter,
                                             ObjectProvider<KnowledgeRepository> knowledge,
                                             GraphPort graph,
                                             VectorIndexPort vectors,
                                             EmbeddingPort embeddings,
                                             EntityResolver resolver) {
        return new KnowledgeService(interpreter, requireRepository(knowledge), graph, vectors, embeddings, resolver);
    }

    private static KnowledgeRepository requireRepository(ObjectProvider<KnowledgeRepository> knowledge) {
        KnowledgeRepository repo = knowledge.getIfAvailable();
        if (repo == null) {
            throw new IllegalStateException(
                    "KnowledgeRepository не сконфигурирован; проверьте memory.store.mode (memory|postgres)");
        }
        return repo;
    }
}
