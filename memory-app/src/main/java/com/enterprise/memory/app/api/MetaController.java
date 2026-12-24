package com.enterprise.memory.app.api;

import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.service.AnswerTemperatureSettings;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.port.DraftRepository;
import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.domain.port.TextToSpeechPort;
import com.enterprise.memory.ingestion.ChunkingSettings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Служебная информация о конфигурации и сводная статистика текущего тенанта. */
@RestController
@RequestMapping("/api/v1/meta")
public class MetaController {

    private final ContentRepository contents;
    private final KnowledgeRepository knowledge;
    private final DraftRepository drafts;
    private final ObjectProvider<LlmPort> llm;
    private final ObjectProvider<EmbeddingPort> embeddings;
    private final ObjectProvider<SpeechToTextPort> stt;
    private final ObjectProvider<TextToSpeechPort> tts;
    private final ObjectProvider<ChunkingSettings> chunking;
    private final PromptLibrary prompts;
    private final AnswerTemperatureSettings answerTemperature;

    private final String appName;
    private final String llmProvider;
    private final String embeddingProvider;
    private final String sttProvider;
    private final String ttsProvider;
    private final String storeMode;
    private final String vectorStore;
    private final String graphStore;

    public MetaController(ContentRepository contents, KnowledgeRepository knowledge, DraftRepository drafts,
                          ObjectProvider<LlmPort> llm, ObjectProvider<EmbeddingPort> embeddings,
                          ObjectProvider<SpeechToTextPort> stt, ObjectProvider<TextToSpeechPort> tts,
                          ObjectProvider<ChunkingSettings> chunking,
                          PromptLibrary prompts, AnswerTemperatureSettings answerTemperature,
                          @Value("${spring.application.name:memory}") String appName,
                          @Value("${memory.ai.provider:deterministic}") String llmProvider,
                          @Value("${memory.ai.embedding.provider:deterministic}") String embeddingProvider,
                          @Value("${memory.ai.stt.provider:fixture}") String sttProvider,
                          @Value("${memory.ai.tts.provider:fixture}") String ttsProvider,
                          @Value("${memory.store.mode:memory}") String storeMode,
                          @Value("${memory.store.vector:memory}") String vectorStore,
                          @Value("${memory.store.graph:memory}") String graphStore) {
        this.contents = contents;
        this.knowledge = knowledge;
        this.drafts = drafts;
        this.llm = llm;
        this.embeddings = embeddings;
        this.stt = stt;
        this.tts = tts;
        this.chunking = chunking;
        this.prompts = prompts;
        this.answerTemperature = answerTemperature;
        this.appName = appName;
        this.llmProvider = llmProvider;
        this.embeddingProvider = embeddingProvider;
        this.sttProvider = sttProvider;
        this.ttsProvider = ttsProvider;
        this.storeMode = storeMode;
        this.vectorStore = vectorStore;
        this.graphStore = graphStore;
    }

    @GetMapping
    public Map<String, Object> info() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("application", appName);
        response.put("tenant", TenantContext.tenantId());
        response.put("actor", TenantContext.actor());
        response.put("llm", llmInfo());
        response.put("embedding", embeddingInfo());
        response.put("stt", provider(sttProvider, stt.getIfAvailable(), SpeechToTextPort::providerId));
        response.put("tts", ttsInfo());
        response.put("chunking", chunking.getIfAvailable(ChunkingSettings::defaults));
        response.put("store", Map.of("mode", storeMode, "vector", vectorStore, "graph", graphStore));
        response.put("features", Map.of(
                "channels", java.util.List.of("text", "document", "voice", "video"),
                "contracts", true,
                "auth", java.util.List.of("jwt", "api-key")));
        return response;
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        String tenantId = TenantContext.tenantId();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("content", contents.count(tenantId));
        response.put("entities", knowledge.countEntities(tenantId));
        response.put("facts", knowledge.countFacts(tenantId));
        response.put("relations", knowledge.findAllRelations(tenantId, 100000).size());
        response.put("drafts", drafts.findAll(tenantId, 100000).size());
        return response;
    }

    private Map<String, Object> llmInfo() {
        Map<String, Object> info = provider(llmProvider, llm.getIfAvailable(), LlmPort::modelId);
        Map<String, Object> temperature = new LinkedHashMap<>();
        temperature.put("source", answerTemperature.configuredExplicitly() ? "configured" : "prompt");
        if (answerTemperature.configuredExplicitly()) {
            temperature.put("configured", answerTemperature.configured());
        }
        temperature.put("memory", answerTemperature.resolve(null,
                prompts.get("answer-with-citations").temperature()));
        temperature.put("free", answerTemperature.resolve(null,
                prompts.get("free-style").temperature()));
        temperature.put("min", AnswerTemperatureSettings.MIN);
        temperature.put("max", AnswerTemperatureSettings.MAX);
        info.put("temperature", temperature);
        return info;
    }

    private Map<String, Object> embeddingInfo() {
        EmbeddingPort port = embeddings.getIfAvailable();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("provider", embeddingProvider);
        info.put("model", port == null ? null : port.modelId());
        info.put("dimensions", port == null ? null : port.dimensions());
        return info;
    }

    private Map<String, Object> ttsInfo() {
        TextToSpeechPort port = tts.getIfAvailable();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("provider", ttsProvider);
        info.put("model", port == null ? null : port.providerId());
        info.put("voice", port == null ? null : port.voice());
        return info;
    }

    private static <T> Map<String, Object> provider(String provider, T port,
                                                    java.util.function.Function<T, String> modelId) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("provider", provider);
        info.put("model", port == null ? null : modelId.apply(port));
        return info;
    }
}
