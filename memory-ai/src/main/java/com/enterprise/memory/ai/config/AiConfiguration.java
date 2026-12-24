package com.enterprise.memory.ai.config;

import java.time.Duration;

import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.enterprise.memory.ai.AiInterpreter;
import com.enterprise.memory.ai.deterministic.DeterministicEmbeddingAdapter;
import com.enterprise.memory.ai.deterministic.DeterministicLlmClient;
import com.enterprise.memory.ai.deterministic.FixtureTranscriptionAdapter;
import com.enterprise.memory.ai.gigachat.GigaChatClient;
import com.enterprise.memory.ai.gigachat.GigaChatLlmClient;
import com.enterprise.memory.ai.gigachat.GigaChatSettings;
import com.enterprise.memory.ai.openai.OpenAiCompatibleLlmClient;
import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.parse.JsonSchemaValidator;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.ai.springai.SpringAiEmbeddingAdapter;
import com.enterprise.memory.ai.springai.SpringAiLlmClient;
import com.enterprise.memory.ai.springai.SpringAiTranscriptionAdapter;
import com.enterprise.memory.ai.tts.FixtureTextToSpeechAdapter;
import com.enterprise.memory.ai.tts.SileroHttpTextToSpeechAdapter;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.ai.whisper.WhisperHttpSpeechToTextAdapter;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.domain.port.TextToSpeechPort;

/**
 * Конфигурация AI-слоя. По умолчанию используются детерминированные реализации
 * (полностью офлайн). Переключение на реальные провайдеры — через свойства memory.ai.*:
 * memory.ai.provider=openai|ollama, memory.ai.embedding.provider=spring-ai,
 * memory.ai.stt.provider=spring-ai.
 */
@Configuration
public class AiConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public PromptLibrary promptLibrary() {
        return new PromptLibrary();
    }

    @Bean
    @ConditionalOnMissingBean
    public JsonSchemaValidator jsonSchemaValidator() {
        return new JsonSchemaValidator();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiOutputParser aiOutputParser(JsonSchemaValidator jsonSchemaValidator) {
        return new AiOutputParser(jsonSchemaValidator);
    }

    @Bean
    @ConditionalOnMissingBean
    public KnowledgeValidator knowledgeValidator() {
        return new KnowledgeValidator();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public RetryExecutor retryExecutor(
            @Value("${memory.ai.retry.max-attempts:3}") int maxAttempts,
            @Value("${memory.ai.retry.backoff-ms:200}") long backoffMs,
            @Value("${memory.ai.retry.multiplier:2.0}") double multiplier,
            @Value("${memory.ai.timeout-ms:60000}") long timeoutMs) {
        return new RetryExecutor(maxAttempts, Duration.ofMillis(backoffMs), multiplier, Duration.ofMillis(timeoutMs));
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.provider", havingValue = "deterministic", matchIfMissing = true)
    public LlmPort deterministicLlmPort() {
        return new DeterministicLlmClient();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.provider", havingValue = "openai")
    public LlmPort openAiLlmPort(ObjectProvider<ChatModel> chatModel,
                                 @Value("${memory.ai.model:gpt-4o-mini}") String modelId) {
        return springAiLlmPort(chatModel, modelId, "openai");
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.provider", havingValue = "ollama")
    public LlmPort ollamaLlmPort(ObjectProvider<ChatModel> chatModel,
                                 @Value("${memory.ai.model:llama3.1}") String modelId) {
        return springAiLlmPort(chatModel, modelId, "ollama");
    }

    /**
     * OpenAI-совместимый API (например OpenScale): нативный REST-клиент с HTTP/1.1 и /chat/completions.
     * Не зависит от Spring AI ChatModel и не конфликтует с OpenAI-профилем.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "memory.ai.provider", havingValue = "openscale")
    public LlmPort openAiCompatibleLlmPort(
            @Value("${memory.ai.openscale.base-url:https://api.openscale.so/v1}") String baseUrl,
            @Value("${memory.ai.openscale.api-key:}") String apiKey,
            @Value("${memory.ai.openscale.model:deepseek/deepseek-v4.1-flash}") String model,
            @Value("${memory.ai.openscale.reasoning-effort:none}") String reasoningEffort,
            @Value("${memory.ai.openscale.temperature:0.1}") double temperature,
            @Value("${memory.ai.openscale.max-tokens:8192}") int maxTokens,
            @Value("${memory.ai.openscale.connect-timeout-ms:10000}") long connectTimeoutMs,
            @Value("${memory.ai.openscale.request-timeout-ms:15000}") long requestTimeoutMs,
            @Value("${memory.ai.openscale.gzip-request:true}") boolean gzipRequest,
            @Value("${memory.ai.openscale.max-attempts:3}") int maxAttempts) {
        return new OpenAiCompatibleLlmClient(baseUrl, apiKey, model, reasoningEffort, temperature, maxTokens,
                Duration.ofMillis(connectTimeoutMs), Duration.ofMillis(requestTimeoutMs), gzipRequest, maxAttempts);
    }

    /**
     * GigaChat (Sber) как LLM-провайдер. Реализация — нативный REST-клиент (OAuth + /chat/completions),
     * без Spring AI: официального стартера под текущую версию Spring AI нет.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "memory.ai.provider", havingValue = "gigachat")
    public LlmPort gigachatLlmPort(
            @Value("${memory.ai.gigachat.auth-url:https://ngw.devices.sberbank.ru:9443/api/v2/oauth}")
            String authUrl,
            @Value("${memory.ai.gigachat.base-url:https://gigachat.devices.sberbank.ru/api/v1}")
            String baseUrl,
            @Value("${memory.ai.gigachat.credentials:}") String credentials,
            @Value("${memory.ai.gigachat.scope:GIGACHAT_API_PERS}") String scope,
            @Value("${memory.ai.gigachat.model:GigaChat-2}") String model,
            @Value("${memory.ai.gigachat.temperature:-1}") double temperature,
            @Value("${memory.ai.gigachat.max-tokens:0}") int maxTokens,
            @Value("${memory.ai.gigachat.connect-timeout-ms:10000}") long connectTimeoutMs,
            @Value("${memory.ai.gigachat.request-timeout-ms:60000}") long requestTimeoutMs,
            @Value("${memory.ai.gigachat.insecure-tls:false}") boolean insecureTls,
            @Value("${memory.ai.gigachat.ca-resource:gigachat/ru-trusted-ca.pem}") String caResource) {
        GigaChatSettings settings = new GigaChatSettings(
                authUrl, baseUrl, credentials, scope, model,
                temperature, maxTokens > 0 ? maxTokens : null,
                Duration.ofMillis(connectTimeoutMs), Duration.ofMillis(requestTimeoutMs),
                insecureTls, caResource);
        return new GigaChatLlmClient(new GigaChatClient(settings), settings);
    }

    private LlmPort springAiLlmPort(ObjectProvider<ChatModel> chatModel, String modelId, String provider) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            throw new MemoryException("AI_PROVIDER_MISSING",
                    "Провайдер " + provider + " выбран, но ChatModel не сконфигурирован. "
                            + "Проверьте spring.ai." + provider + ".chat.enabled и ключи доступа.");
        }
        return new SpringAiLlmClient(model, modelId);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiInterpreter aiInterpreter(LlmPort llmPort, PromptLibrary promptLibrary, AiOutputParser parser,
                                       KnowledgeValidator knowledgeValidator, RetryExecutor retryExecutor) {
        return new AiInterpreter(llmPort, promptLibrary, parser, knowledgeValidator, retryExecutor);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.embedding.provider", havingValue = "deterministic",
            matchIfMissing = true)
    public EmbeddingPort deterministicEmbeddingPort(
            @Value("${memory.ai.embedding.dimensions:384}") int dimensions) {
        return new DeterministicEmbeddingAdapter(dimensions);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.embedding.provider", havingValue = "spring-ai")
    public EmbeddingPort springAiEmbeddingPort(ObjectProvider<EmbeddingModel> embeddingModel,
                                               @Value("${memory.ai.embedding.model:text-embedding-3-small}")
                                               String modelId) {
        EmbeddingModel model = embeddingModel.getIfAvailable();
        if (model == null) {
            throw new MemoryException("EMBEDDING_PROVIDER_MISSING",
                    "Выбран spring-ai провайдер эмбеддингов, но EmbeddingModel не сконфигурирован.");
        }
        return new SpringAiEmbeddingAdapter(model, modelId);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.stt.provider", havingValue = "fixture", matchIfMissing = true)
    public SpeechToTextPort fixtureTranscriptionPort() {
        return new FixtureTranscriptionAdapter();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.stt.provider", havingValue = "spring-ai")
    public SpeechToTextPort springAiTranscriptionPort(ObjectProvider<TranscriptionModel> transcriptionModel,
                                                      @Value("${memory.ai.stt.model:whisper-1}") String modelId) {
        TranscriptionModel model = transcriptionModel.getIfAvailable();
        if (model == null) {
            throw new MemoryException("STT_PROVIDER_MISSING",
                    "Выбран spring-ai провайдер распознавания речи, но TranscriptionModel не сконфигурирован.");
        }
        return new SpringAiTranscriptionAdapter(model, modelId);
    }

    /** Локальный Whisper с OpenAI-совместимым API (self-hosted в Docker). */
    @Bean
    @ConditionalOnProperty(name = "memory.ai.stt.provider", havingValue = "whisper-http")
    public SpeechToTextPort whisperHttpTranscriptionPort(
            @Value("${memory.ai.stt.base-url:http://localhost:8000}") String baseUrl,
            @Value("${memory.ai.stt.model:whisper-1}") String model,
            @Value("${memory.ai.stt.language:ru}") String language,
            @Value("${memory.ai.stt.api-key:}") String apiKey,
            @Value("${memory.ai.stt.timeout-ms:120000}") long timeoutMs) {
        return new WhisperHttpSpeechToTextAdapter(baseUrl, model, language, apiKey, Duration.ofMillis(timeoutMs));
    }

    @Bean
    @ConditionalOnProperty(name = "memory.ai.tts.provider", havingValue = "fixture", matchIfMissing = true)
    public TextToSpeechPort fixtureTextToSpeechPort() {
        return new FixtureTextToSpeechAdapter();
    }

    /** Локальный Silero TTS (self-hosted HTTP-сайдкар в Docker). */
    @Bean
    @ConditionalOnProperty(name = "memory.ai.tts.provider", havingValue = "silero-http")
    public TextToSpeechPort sileroHttpTextToSpeechPort(
            @Value("${memory.ai.tts.base-url:http://localhost:9000}") String baseUrl,
            @Value("${memory.ai.tts.model:v4_ru}") String model,
            @Value("${memory.ai.tts.voice:baya}") String voice,
            @Value("${memory.ai.tts.sample-rate:48000}") int sampleRate,
            @Value("${memory.ai.tts.timeout-ms:180000}") long timeoutMs) {
        return new SileroHttpTextToSpeechAdapter(baseUrl, model, voice, sampleRate, Duration.ofMillis(timeoutMs));
    }
}
