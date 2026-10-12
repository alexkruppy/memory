package com.enterprise.memory.ai;

import com.enterprise.memory.ai.parse.AiOutputParser;
import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.prompt.PromptTemplate;
import com.enterprise.memory.ai.resilience.RetryExecutor;
import com.enterprise.memory.ai.validation.KnowledgeValidator;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.error.ValidationFailedException;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.port.LlmPort;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AI-интерпретатор: превращает нормализованный контент в проверенную структуру знаний.
 * Отвечает за рендеринг промпта, вызов LLM, повторные попытки по таймаутам/ошибкам,
 * повтор с «ремонтной» инструкцией при невалидном JSON и семантическую проверку в Java.
 */
public class AiInterpreter {

    public static final String EXTRACTION_PROMPT = "knowledge-extraction";
    public static final String SUMMARY_PROMPT = "content-summary";

    private final LlmPort llm;
    private final PromptLibrary prompts;
    private final AiOutputParser parser;
    private final KnowledgeValidator validator;
    private final RetryExecutor retry;

    public AiInterpreter(LlmPort llm, PromptLibrary prompts, AiOutputParser parser,
                         KnowledgeValidator validator, RetryExecutor retry) {
        this.llm = llm;
        this.prompts = prompts;
        this.parser = parser;
        this.validator = validator;
        this.retry = retry;
    }

    public KnowledgeValidator.ValidatedExtraction extract(String sourceId, SourceType sourceType,
                                                          String title, String text, String language) {
        PromptTemplate template = prompts.get(EXTRACTION_PROMPT);
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("language", language == null ? "ru" : language);
        variables.put("sourceId", sourceId);
        variables.put("sourceType", sourceType == null ? "TEXT" : sourceType.name());
        variables.put("title", title == null ? "" : title);
        variables.put("content", text == null ? "" : text);

        AtomicReference<String> lastError = new AtomicReference<>();
        Callable<KnowledgeValidator.ValidatedExtraction> action = () -> {
            PromptTemplate.RenderedPrompt rendered = template.format(variables);
            String system = rendered.system();
            if (lastError.get() != null) {
                system = system + "\n\n[ПОВТОР] Предыдущий ответ не прошёл проверку: " + lastError.get()
                        + "\nВерни строго один JSON-объект описанной структуры, без markdown.";
            }
            try {
                LlmPort.LlmResponse response = llm.complete(new LlmPort.LlmRequest(
                        template.id(), system, rendered.user(), template.temperature(), template.maxTokens(),
                        variables));
                ExtractionPayload payload = parser.parse(response.content(), template.schema(), ExtractionPayload.class);
                return validator.validate(payload, text);
            } catch (ValidationFailedException e) {
                lastError.set(String.join("; ", e.violations()));
                throw e;
            }
        };
        return retry.execute("knowledge-extraction", action, AiInterpreter::isRetryable);
    }

    /** Краткое резюме контента (необязательный шаг). */
    public String summarize(String title, String text, String language) {
        PromptTemplate template = prompts.get(SUMMARY_PROMPT);
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("language", language == null ? "ru" : language);
        variables.put("title", title == null ? "" : title);
        variables.put("content", text == null ? "" : text);
        PromptTemplate.RenderedPrompt rendered = template.format(variables);
        return retry.execute("content-summary", () -> llm.complete(new LlmPort.LlmRequest(
                        template.id(), rendered.system(), rendered.user(), template.temperature(),
                        template.maxTokens(), variables)).content().strip(),
                AiInterpreter::isRetryable);
    }

    public String modelId() {
        return llm.modelId();
    }

    public boolean deterministic() {
        return llm.deterministic();
    }

    private static boolean isRetryable(Throwable error) {
        if (error instanceof ValidationFailedException) {
            return true;
        }
        return error instanceof MemoryException memory && memory.retryable();
    }
}
