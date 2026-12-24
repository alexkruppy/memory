package com.enterprise.memory.orchestrator.config;

import com.enterprise.memory.contract.ContractAgent;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.ingestion.IngestionService;
import com.enterprise.memory.knowledge.KnowledgeService;
import com.enterprise.memory.orchestrator.JobPlanner;
import com.enterprise.memory.orchestrator.PipelineOrchestrator;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Конфигурация планировщика и исполнителя сквозного сценария. */
@Configuration
public class PipelineConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JobPlanner jobPlanner() {
        return new JobPlanner();
    }

    @Bean
    @ConditionalOnMissingBean
    public PipelineOrchestrator pipelineOrchestrator(JobPlanner jobPlanner, IngestionService ingestion,
                                                     KnowledgeService knowledge,
                                                     ObjectProvider<ContentRepository> contents,
                                                     HybridRetrievalService retrieval,
                                                     ContractAgent contractAgent) {
        ContentRepository repo = contents.getIfAvailable();
        if (repo == null) {
            throw new IllegalStateException(
                    "ContentRepository не сконфигурирован; проверьте memory.store.mode (memory|postgres)");
        }
        return new PipelineOrchestrator(jobPlanner, ingestion, knowledge, repo, retrieval, contractAgent);
    }
}