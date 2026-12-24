package com.enterprise.memory.ai.deterministic;

import com.enterprise.memory.ai.parse.JsonSupport;
import com.enterprise.memory.domain.port.LlmPort;

import java.util.List;
import java.util.Map;

/**
 * Детерминированный локальный «LLM»: тот же контракт, что и у внешней модели,
 * но ответ строится правилами. Обеспечивает работу сквозного сценария без сети и ключей.
 */
public class DeterministicLlmClient implements LlmPort {

    public static final String MODEL_ID = "deterministic-rules-v1";

    private final RuleBasedExtractor extractor;

    public DeterministicLlmClient() {
        this(new RuleBasedExtractor());
    }

    public DeterministicLlmClient(RuleBasedExtractor extractor) {
        this.extractor = extractor;
    }

    @Override
    public String modelId() {
        return MODEL_ID;
    }

    @Override
    public boolean deterministic() {
        return true;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        long start = System.nanoTime();
        Map<String, Object> attrs = request.attributes();
        String content = switch (request.task()) {
            case "knowledge-extraction" -> extract(attrs);
            case "content-summary" -> summarize(attrs);
            default -> "{}";
        };
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        return new LlmResponse(content, MODEL_ID, null, null, elapsedMs, true);
    }

    private String extract(Map<String, Object> attrs) {
        String sourceId = str(attrs.get("sourceId"));
        String text = str(attrs.get("content"));
        String language = str(attrs.get("language"));
        return JsonSupport.toJson(extractor.extract(sourceId, text, language));
    }

    private String summarize(Map<String, Object> attrs) {
        List<RuleBasedExtractor.Sentence> sentences = RuleBasedExtractor.sentences(str(attrs.get("content")));
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (RuleBasedExtractor.Sentence sentence : sentences) {
            if (count >= 3 || sb.length() > 600) {
                break;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(sentence.text());
            count++;
        }
        return sb.length() == 0 ? "Текст не содержит достаточного контента для резюме." : sb.toString();
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
