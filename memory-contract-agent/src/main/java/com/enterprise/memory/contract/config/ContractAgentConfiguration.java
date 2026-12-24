package com.enterprise.memory.contract.config;

import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.contract.ContractAgent;
import com.enterprise.memory.domain.port.DraftRepository;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.LlmPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Конфигурация агента черновиков договоров. */
@Configuration
public class ContractAgentConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ContractAgent contractAgent(LlmPort llm, PromptLibrary prompts, AiOutputParser parser,
                                       RetryExecutor retry, ObjectProvider<DraftRepository> drafts,
                                       KnowledgeRepository knowledge) {
        DraftRepository repo = drafts.getIfAvailable();
        if (repo == null) {
            throw new IllegalStateException(
                    "DraftRepository не сконфигурирован; проверьте memory.store.mode (memory|postgres)");
        }
        return new ContractAgent(llm, prompts, parser, retry, knowledge, repo);
    }
}