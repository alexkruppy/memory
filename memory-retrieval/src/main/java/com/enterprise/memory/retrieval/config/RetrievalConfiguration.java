package com.enterprise.memory.retrieval.config;

import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Конфигурация гибридного поиска. */
@Configuration
public class RetrievalConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public HybridRetrievalService hybridRetrievalService(EmbeddingPort embeddings, VectorIndexPort vectors,
                                                         ContentRepository contents,
                                                         KnowledgeRepository knowledge, GraphPort graph) {
        return new HybridRetrievalService(embeddings, vectors, contents, knowledge, graph);
    }
}