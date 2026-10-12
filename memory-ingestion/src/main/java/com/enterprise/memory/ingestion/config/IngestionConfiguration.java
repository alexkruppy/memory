package com.enterprise.memory.ingestion.config;

import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.ingestion.DocumentTextExtractor;
import com.enterprise.memory.ingestion.IngestionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Конфигурация модуля ingestion. {@link IngestionService} создаётся автоматически,
 * когда он не определён приложением; провайдер распознавания речи берётся из AI-слоя.
 */
@Configuration
public class IngestionConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DocumentTextExtractor documentTextExtractor() {
        return new DocumentTextExtractor();
    }

    @Bean
    @ConditionalOnMissingBean
    public IngestionService ingestionService(ObjectProvider<SpeechToTextPort> stt,
                                             DocumentTextExtractor documentTextExtractor) {
        SpeechToTextPort port = stt.getIfAvailable();
        if (port == null) {
            throw new IllegalStateException(
                    "SpeechToTextPort не сконфигурирован; проверьте memory.ai.stt.provider (fixture|spring-ai)");
        }
        return new IngestionService(port, documentTextExtractor);
    }
}