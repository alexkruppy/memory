package com.enterprise.memory.ingestion.config;

import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.ingestion.ChunkingSettings;
import com.enterprise.memory.ingestion.DocumentTextExtractor;
import com.enterprise.memory.ingestion.IngestionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
    public ChunkingSettings chunkingSettings(
            @Value("${memory.ingest.chunk.text-max-chars:1200}") int textMaxChars,
            @Value("${memory.ingest.chunk.text-min-chars:200}") int textMinChars,
            @Value("${memory.ingest.chunk.text-overlap-chars:150}") int textOverlapChars,
            @Value("${memory.ingest.chunk.audio-max-seconds:60}") long audioMaxSeconds,
            @Value("${memory.ingest.chunk.audio-max-chars:1200}") int audioMaxChars,
            @Value("${memory.ingest.chunk.audio-overlap-seconds:5}") long audioOverlapSeconds) {
        return new ChunkingSettings(textMaxChars, textMinChars, textOverlapChars,
                audioMaxSeconds, audioMaxChars, audioOverlapSeconds);
    }

    @Bean
    @ConditionalOnMissingBean
    public IngestionService ingestionService(ObjectProvider<SpeechToTextPort> stt,
                                             DocumentTextExtractor documentTextExtractor,
                                             ChunkingSettings chunkingSettings) {
        SpeechToTextPort port = stt.getIfAvailable();
        if (port == null) {
            throw new IllegalStateException(
                    "SpeechToTextPort не сконфигурирован; проверьте memory.ai.stt.provider (fixture|spring-ai)");
        }
        return new IngestionService(port, documentTextExtractor, chunkingSettings);
    }
}
