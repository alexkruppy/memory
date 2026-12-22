package com.enterprise.memory.app.service;

import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.prompt.PromptTemplate;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ответы на вопросы по корпоративной памяти с цитатами.
 * Использует гибридный поиск (вектор + текст + граф), а затем либо LLM,
 * либо экстрактивный детерминированный ответ, если LLM отключена/недоступна.
 */
@Service
public class AskService {

    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{Nd}]+");
    private static final Set<String> STOP = Set.of(
            "что", "как", "где", "когда", "кто", "какой", "какая", "какие", "каком", "каких",
            "для", "при", "про", "или", "если", "это", "этот", "эта", "эти", "был", "была",
            "было", "были", "есть", "по", "на", "не", "ни", "но", "из", "от", "до", "за",
            "the", "and", "for", "with", "what", "when", "where", "which", "who", "how", "is", "are");

    private final HybridRetrievalService retrieval;
    private final LlmPort llm;
    private final PromptLibrary prompts;

    public AskService(HybridRetrievalService retrieval, LlmPort llm, PromptLibrary prompts) {
        this.retrieval = retrieval;
        this.llm = llm;
        this.prompts = prompts;
    }

    public AskResponse ask(String tenantId, String question, int topK) {
        String cleanQuestion = question == null ? "" : question.strip();
        int limit = topK <= 0 ? 8 : Math.min(topK, 20);
        RetrievalQuery query = new RetrievalQuery(cleanQuestion, limit, Set.of(), null, true, 2, Set.of());
        RetrievalResult result = retrieval.search(tenantId, query);

        List<RetrievedItem> items = result.items();
        if (items.isEmpty()) {
            return new AskResponse(cleanQuestion,
                    "В корпоративной памяти пока недостаточно данных для ответа на этот вопрос. "
                            + "Загрузите связанные документы, заметки или расшифровки встреч и повторите вопрос.",
                    llm.modelId(), llm.deterministic(), List.of(),
                    Map.of("retrieved", 0, "topK", limit, "fallback", true));
        }

        List<AskResponse.Citation> citations = new ArrayList<>();
        StringBuilder context = new StringBuilder();
        int index = 0;
        for (RetrievedItem item : items) {
            index++;
            String quote = safe(item.quote());
            String text = safe(item.text());
            String snippet = !text.isBlank() ? text : quote;
            citations.add(new AskResponse.Citation(
                    index, item.itemType() == null ? "" : item.itemType().name(),
                    safe(item.title()), safe(item.sourceId()), safe(item.contentId()),
                    blankToNull(item.locator()), blankToNull(quote), blankToNull(text), item.score()));

            if (context.length() > 0) {
                context.append("\n\n");
            }
            context.append('[').append(index).append("] ");
            if (!safe(item.title()).isBlank()) {
                context.append(safe(item.title())).append(". ");
            }
            if (!safe(item.sourceId()).isBlank()) {
                context.append("Источник: ").append(item.sourceId()).append(". ");
            }
            if (!safe(item.locator()).isBlank()) {
                context.append("Место: ").append(item.locator()).append(". ");
            }
            context.append(truncate(snippet, 1200));
        }

        String answer;
        String model;
        boolean deterministic;
        boolean fallback = false;
        if (llm.deterministic()) {
            answer = extractiveAnswer(cleanQuestion, items);
            model = llm.modelId();
            deterministic = true;
            fallback = true;
        } else {
            try {
                PromptTemplate template = prompts.get("answer-with-citations");
                PromptTemplate.RenderedPrompt prompt = template.format(Map.of(
                        "question", cleanQuestion,
                        "context", context.toString()));
                LlmPort.LlmResponse response = llm.complete(new LlmPort.LlmRequest(
                        prompt.id(), prompt.system(), prompt.user(),
                        prompt.temperature(), prompt.maxTokens(), Map.of("task", "qa")));
                String content = response == null || response.content() == null ? "" : response.content().strip();
                if (content.isBlank()) {
                    answer = extractiveAnswer(cleanQuestion, items);
                    model = llm.modelId();
                    deterministic = true;
                    fallback = true;
                } else {
                    answer = content;
                    model = response.model() == null || response.model().isBlank()
                            ? llm.modelId() : response.model();
                    deterministic = response.deterministic();
                }
            } catch (RuntimeException e) {
                answer = extractiveAnswer(cleanQuestion, items);
                model = llm.modelId();
                deterministic = true;
                fallback = true;
            }
        }

        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("retrieved", items.size());
        diagnostics.put("topK", limit);
        diagnostics.put("citations", citations.size());
        diagnostics.put("fallback", fallback);
        diagnostics.put("search", result.diagnostics());
        return new AskResponse(cleanQuestion, answer, model, deterministic, citations, diagnostics);
    }

    /** Экстрактивный ответ: выбирает наиболее релевантные предложения из фрагментов. */
    private static String extractiveAnswer(String question, List<RetrievedItem> items) {
        List<String> tokens = tokens(question);
        List<String> lines = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int index = 0;
        for (RetrievedItem item : items) {
            index++;
            if (lines.size() >= 4) {
                break;
            }
            String source = !safe(item.quote()).isBlank() ? item.quote() : item.text();
            String best = bestSentence(source, tokens);
            if (best.isBlank()) {
                continue;
            }
            String line = truncate(best, 320) + " [" + index + "]";
            if (seen.add(line.toLowerCase(Locale.ROOT))) {
                lines.add(line);
            }
        }
        if (lines.isEmpty()) {
            return "Найденные материалы не содержат достаточно текста для ответа. Откройте результаты поиска ниже.";
        }
        StringBuilder answer = new StringBuilder("По данным корпоративной памяти:\n");
        for (String line : lines) {
            answer.append("• ").append(line).append('\n');
        }
        return answer.toString().strip();
    }

    private static String bestSentence(String text, List<String> tokens) {
        String clean = safe(text).strip();
        if (clean.isBlank()) {
            return "";
        }
        String[] sentences = clean.split("(?<=[.!?])\\s+|\\n+");
        String best = "";
        int bestScore = -1;
        for (String sentence : sentences) {
            String s = sentence.strip();
            if (s.isBlank()) {
                continue;
            }
            String lower = s.toLowerCase(Locale.ROOT);
            int score = 0;
            for (String token : tokens) {
                if (lower.contains(token)) {
                    score++;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best.isBlank() ? clean : best;
    }

    private static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        var matcher = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String token = matcher.group();
            if (token.length() >= 3 && !STOP.contains(token)) {
                out.add(token);
            }
        }
        return out;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String truncate(String text, int max) {
        String value = safe(text).strip();
        return value.length() <= max ? value : value.substring(0, max).stripTrailing() + "…";
    }
}
