package com.enterprise.memory.app.service;

import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.ai.prompt.PromptTemplate;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
 *
 * <p>Для приветствий и светской беседы, а также при явно включённом режиме
 * «свободный стиль» поиск по памяти не выполняется: ассистент отвечает живо
 * и без обязательных цитат.</p>
 */
@Service
public class AskService {

    private static final Logger log = LoggerFactory.getLogger(AskService.class);

    private static final String NO_MEMORY_ANSWER =
            "В корпоративной памяти пока недостаточно данных для ответа на этот вопрос. "
                    + "Загрузите связанные документы, заметки или расшифровки встреч и повторите вопрос.";

    private static final int MAX_HISTORY_MESSAGES = 12;
    private static final int MAX_HISTORY_MESSAGE_CHARS = 4000;
    private static final int MAX_HISTORY_TOTAL_CHARS = 12000;

    private static final String HOW_ARE_YOU =
            "(?:как\\s+(?:(?:у\\s+)?(?:тебя|вас)\\s+)?(?:дела|делишки|настроение|жизнь|оно|сам|сама|ты|вы)"
                    + "(?:\\s+(?:сегодня|вообще|сейчас))?(?:\\s+у\\s+(?:тебя|вас))?"
                    + "|как\\s+поживаешь(?:те)?|как\\s+(?:твои|ваши)\\s+дела"
                    + "|как\\s+у\\s+(?:тебя|вас)"
                    + "|что\\s+нового|что\\s+происходит"
                    + "|чем\\s+(?:(?:ты|вы)\\s+)?занимаешься|чем\\s+(?:(?:ты|вы)\\s+)?занимаетесь)";

    private static final String IDENTITY =
            "(?:кто\\s+(?:ты|вы)(?:\\s+(?:такой|такая|такое))?"
                    + "|(?:расскажи|расскажите|поведай|поведайте)\\s+о\\s+себе"
                    + "|представься|представьтесь"
                    + "|что\\s+(?:(?:ты|вы)\\s+)?(?:умеешь|умеете|можешь|можете)"
                    + "|чем\\s+(?:(?:ты|вы)\\s+)?можешь\\s+помочь|чем\\s+(?:(?:ты|вы)\\s+)?можете\\s+помочь"
                    + "|как\\s+(?:ты|вы)\\s+работаешь|как\\s+(?:ты|вы)\\s+работаете)";

    private static final String THANKS =
            "(?:(?:большое|огромное)\\s+)?(?:спасибо|благодарю)(?:\\s+(?:большое|огромное|тебе|вам))*"
                    + "|(?:thanks|thank\\s+you)(?:\\s+(?:a\\s+lot|so\\s+much))?";

    private static final String BYE =
            "(?:пока|до\\s+свидания|до\\s+встречи|увидимся|прощай(?:те)?|bye(?:\\s+bye)?)";

    private static final Pattern HOW_ARE_YOU_PATTERN = Pattern.compile(HOW_ARE_YOU);
    private static final Pattern IDENTITY_PATTERN = Pattern.compile(IDENTITY);
    private static final Pattern THANKS_PATTERN = Pattern.compile(THANKS);
    private static final Pattern BYE_PATTERN = Pattern.compile(BYE);

    private static final Pattern SMALL_TALK_CORE = Pattern.compile(
            "^(?:" + HOW_ARE_YOU + "|" + IDENTITY + "|" + THANKS + "|" + BYE + ")"
                    + "(?:\\s+(?:(?:и|а|ну)\\s+)?(?:"
                    + HOW_ARE_YOU + "|" + IDENTITY + "|" + THANKS + "|" + BYE + "))*$");

    private static final Pattern LEADING_FILLER = Pattern.compile(
            "^(?:(?:ну|а|и|слушай(?:те)?|подскажи(?:те)?|скажи(?:те)?)\\s+)+");

    private static final Pattern LEADING_GREETING = Pattern.compile(
            "^(?:приветствую|привет|здравствуйте|здравствуй|"
                    + "добр(?:ый|ое|ого)\\s+(?:день|дня|утро|утра|вечер|вечера|времени\\s+суток)|"
                    + "добрых\\s+суток|хай|салют|hello|hi|hey)"
                    + "(?:\\s+(?:тебе|вам|друг|коллега|дружище|всем|снова|опять))*\\s*");

    private static final Pattern TRAILING_ADDRESS = Pattern.compile(
            "(?:\\s+(?:друг|коллега|дружище|ассистент|таймген|taimgen))+\\s*$");

    private final HybridRetrievalService retrieval;
    private final LlmPort llm;
    private final PromptLibrary prompts;
    private final AnswerTemperatureSettings temperatureSettings;

    public AskService(HybridRetrievalService retrieval, LlmPort llm, PromptLibrary prompts) {
        this(retrieval, llm, prompts, new AnswerTemperatureSettings((Double) null));
    }

    @Autowired
    public AskService(HybridRetrievalService retrieval, LlmPort llm, PromptLibrary prompts,
                      AnswerTemperatureSettings temperatureSettings) {
        this.retrieval = retrieval;
        this.llm = llm;
        this.prompts = prompts;
        this.temperatureSettings = temperatureSettings == null
                ? new AnswerTemperatureSettings((Double) null)
                : temperatureSettings;
    }

    public AskResponse ask(String tenantId, String question, int topK) {
        return ask(tenantId, question, topK, false, List.of());
    }

    public AskResponse ask(String tenantId, String question, int topK, boolean freeStyle) {
        return ask(tenantId, question, topK, freeStyle, List.of());
    }

    public AskResponse ask(String tenantId, String question, int topK, boolean freeStyle,
                           List<LlmPort.ChatMessage> history) {
        return ask(tenantId, question, topK, freeStyle, history, null);
    }

    /**
     * Ответ на вопрос с необязательной температурой LLM. Если температура не
     * передана, используется общая настройка сервера, а затем значение промпта.
     */
    public AskResponse ask(String tenantId, String question, int topK, boolean freeStyle,
                           List<LlmPort.ChatMessage> history, Double requestedTemperature) {
        temperatureSettings.validateRequested(requestedTemperature);
        String cleanQuestion = question == null ? "" : question.strip();
        int limit = topK <= 0 ? 8 : Math.min(topK, 20);
        List<LlmPort.ChatMessage> dialogue = sanitizeHistory(history);

        boolean smallTalk = isSmallTalk(cleanQuestion);
        if (freeStyle || smallTalk) {
            return freeStyleAnswer(cleanQuestion, limit,
                    freeStyle ? "requested" : "smalltalk", smallTalk, dialogue, requestedTemperature);
        }

        RetrievalQuery query = new RetrievalQuery(cleanQuestion, limit, Set.of(), null, true, 2, Set.of());
        RetrievalResult result = retrieval.search(tenantId, query);
        List<RetrievedItem> items = result.items();
        if (items.isEmpty()) {
            double temperature = temperatureSettings.resolve(requestedTemperature,
                    prompts.get("answer-with-citations").temperature());
            Map<String, Object> diagnostics = new LinkedHashMap<>();
            diagnostics.put("mode", "memory");
            diagnostics.put("retrieved", 0);
            diagnostics.put("topK", limit);
            diagnostics.put("citations", 0);
            diagnostics.put("fallback", true);
            diagnostics.put("historyMessages", dialogue.size());
            diagnostics.put("temperature", temperature);
            return new AskResponse(cleanQuestion, NO_MEMORY_ANSWER,
                    llm.modelId(), llm.deterministic(), List.of(), diagnostics);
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

        PromptTemplate template = prompts.get("answer-with-citations");
        double temperature = temperatureSettings.resolve(requestedTemperature, template.temperature());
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
                PromptTemplate.RenderedPrompt prompt = template.format(Map.of(
                        "question", cleanQuestion,
                        "context", context.toString()));
                LlmPort.LlmResponse response = llm.complete(new LlmPort.LlmRequest(
                        prompt.id(), prompt.system(), prompt.user(),
                        temperature, prompt.maxTokens(), Map.of("task", "qa"), dialogue));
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
                log.warn("LLM answer failed, using extractive fallback: {}: {}",
                        e.getClass().getSimpleName(), e.getMessage());
                answer = extractiveAnswer(cleanQuestion, items);
                model = llm.modelId();
                deterministic = true;
                fallback = true;
            }
        }

        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("mode", "memory");
        diagnostics.put("retrieved", items.size());
        diagnostics.put("topK", limit);
        diagnostics.put("citations", citations.size());
        diagnostics.put("fallback", fallback);
        diagnostics.put("historyMessages", dialogue.size());
        diagnostics.put("search", result.diagnostics());
        diagnostics.put("temperature", temperature);
        return new AskResponse(cleanQuestion, answer, model, deterministic, citations, diagnostics);
    }

    /** Свободный ответ: без поиска по памяти и без цитат. */
    private AskResponse freeStyleAnswer(String question, int limit, String reason, boolean smallTalk,
                                        List<LlmPort.ChatMessage> history, Double requestedTemperature) {
        PromptTemplate template = prompts.get("free-style");
        double temperature = temperatureSettings.resolve(requestedTemperature, template.temperature());
        String answer;
        String model = llm.modelId();
        boolean deterministic = llm.deterministic();
        boolean fallback = false;

        if (deterministic) {
            answer = deterministicFreeAnswer(question, !smallTalk);
            fallback = true;
        } else {
            try {
                String note = smallTalk
                        ? ""
                        : "Поиск по корпоративной памяти в этом режиме не выполняется. "
                        + "Не выдумывай факты о компании, её документах и сотрудниках; "
                        + "если вопрос о них, честно скажи, что для этого нужен ответ по памяти с цитатами.";
                PromptTemplate.RenderedPrompt prompt = template.format(Map.of(
                        "question", question,
                        "note", note));
                LlmPort.LlmResponse response = llm.complete(new LlmPort.LlmRequest(
                        prompt.id(), prompt.system(), prompt.user(),
                        temperature, prompt.maxTokens(), Map.of("task", "free-answer"), history));
                String content = response == null || response.content() == null ? "" : response.content().strip();
                if (content.isBlank()) {
                    answer = deterministicFreeAnswer(question, !smallTalk);
                    fallback = true;
                    deterministic = true;
                } else {
                    answer = content;
                    model = response.model() == null || response.model().isBlank()
                            ? llm.modelId() : response.model();
                    deterministic = response.deterministic();
                }
            } catch (RuntimeException e) {
                log.warn("LLM free-style answer failed, using built-in reply: {}: {}",
                        e.getClass().getSimpleName(), e.getMessage());
                answer = deterministicFreeAnswer(question, !smallTalk);
                fallback = true;
                deterministic = true;
            }
        }

        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("mode", "free");
        diagnostics.put("retrieved", 0);
        diagnostics.put("topK", limit);
        diagnostics.put("citations", 0);
        diagnostics.put("fallback", fallback);
        diagnostics.put("freeStyle", true);
        diagnostics.put("freeStyleReason", reason);
        diagnostics.put("historyMessages", history.size());
        diagnostics.put("temperature", temperature);
        return new AskResponse(question, answer, model, deterministic, List.of(), diagnostics);
    }

    /**
     * Оставляет только безопасные реплики user/assistant, ограничивает длину
     * и сохраняет самые свежие сообщения, чтобы не раздувать запрос к LLM.
     */
    static List<LlmPort.ChatMessage> sanitizeHistory(List<LlmPort.ChatMessage> history) {
        if (history == null || history.isEmpty()) {
            return List.of();
        }
        List<LlmPort.ChatMessage> newestFirst = new ArrayList<>();
        int remaining = MAX_HISTORY_TOTAL_CHARS;
        for (int i = history.size() - 1; i >= 0; i--) {
            LlmPort.ChatMessage message = history.get(i);
            if (message == null || (!message.isUser() && !message.isAssistant())) {
                continue;
            }
            String content = safe(message.content()).strip();
            if (content.isBlank()) {
                continue;
            }
            if (content.length() > MAX_HISTORY_MESSAGE_CHARS) {
                content = content.substring(0, MAX_HISTORY_MESSAGE_CHARS).stripTrailing();
            }
            if (content.length() > remaining) {
                content = content.substring(0, remaining).stripTrailing();
            }
            if (content.isBlank()) {
                break;
            }
            newestFirst.add(new LlmPort.ChatMessage(message.role(), content));
            remaining -= content.length();
            if (newestFirst.size() >= MAX_HISTORY_MESSAGES || remaining <= 0) {
                break;
            }
        }
        List<LlmPort.ChatMessage> result = new ArrayList<>(newestFirst.size());
        for (int i = newestFirst.size() - 1; i >= 0; i--) {
            result.add(newestFirst.get(i));
        }
        return List.copyOf(result);
    }

    /** Распознаёт приветствия, благодарности, прощания и вопросы «как дела / кто ты». */
    static boolean isSmallTalk(String question) {
        String text = normalize(question);
        if (text.isBlank()) {
            return false;
        }
        text = stripLeadingFillers(text);
        boolean greeted = false;
        var greeting = LEADING_GREETING.matcher(text);
        if (greeting.find()) {
            greeted = true;
            text = greeting.replaceFirst("").strip();
            text = stripLeadingFillers(text);
        }
        text = TRAILING_ADDRESS.matcher(text).replaceFirst("").strip();
        if (text.isBlank()) {
            return greeted;
        }
        return SMALL_TALK_CORE.matcher(text).matches();
    }

    /** Дружелюбный детерминированный ответ, когда внешняя LLM отключена или недоступна. */
    private static String deterministicFreeAnswer(String question, boolean explicitFreeStyle) {
        String text = stripLeadingFillers(normalize(question));
        var greeting = LEADING_GREETING.matcher(text);
        String core = greeting.find() ? greeting.replaceFirst("").strip() : text;
        core = stripLeadingFillers(core);
        core = TRAILING_ADDRESS.matcher(core).replaceFirst("").strip();

        if (BYE_PATTERN.matcher(core).matches()) {
            return "До встречи! Возвращайтесь, когда понадобится помощь по корпоративной памяти.";
        }
        if (THANKS_PATTERN.matcher(core).matches()) {
            return "Пожалуйста! Рад был помочь. Если нужно что-то найти в корпоративной памяти, просто спросите.";
        }
        if (HOW_ARE_YOU_PATTERN.matcher(core).matches()) {
            return "Здравствуйте! У меня всё хорошо, спасибо, что спросили. А у вас как дела? "
                    + "Чем могу помочь по корпоративной памяти?";
        }
        if (IDENTITY_PATTERN.matcher(core).matches()) {
            return "Я — ассистент корпоративной памяти TAIMGEN. Отвечаю на вопросы по загруженным документам "
                    + "с цитатами, а в свободном стиле могу поддержать беседу или ответить на общий вопрос. Чем помочь?";
        }
        if (isSmallTalk(question)) {
            return "Здравствуйте! Рад вас видеть. Чем могу помочь по корпоративной памяти?";
        }
        if (explicitFreeStyle) {
            return "Я готов помочь! Сейчас доступен упрощённый режим ответа без языковой модели. "
                    + "Задайте вопрос по корпоративной памяти — найду фрагменты и процитирую источники.";
        }
        return NO_MEMORY_ANSWER;
    }

    private static String normalize(String value) {
        return safe(value).toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N}\\s]+", " ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private static String stripLeadingFillers(String text) {
        return LEADING_FILLER.matcher(text).replaceFirst("").strip();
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
            int score = 0;
            for (String term : tokens) {
                if (TextSupport.containsSearchTerm(s, term)) {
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
        return TextSupport.searchTerms(text);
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
