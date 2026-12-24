package com.enterprise.memory.app.service;

import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.LlmPort;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.domain.retrieval.RetrievedItem;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AskServiceTest {

    private final PromptLibrary prompts = new PromptLibrary();

    @Test
    @DisplayName("Приветствие отвечает в свободном стиле без поиска и цитат")
    void greetingUsesFreeStyleWithoutRetrieval() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm("test-model", false, "Привет! У меня всё отлично 😊 Чем помочь?", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Привет, как дела?", 8);

        assertThat(response.answer()).contains("отлично");
        assertThat(response.citations()).isEmpty();
        assertThat(response.diagnostics())
                .containsEntry("mode", "free")
                .containsEntry("freeStyle", true)
                .containsEntry("freeStyleReason", "smalltalk");
        assertThat(response.diagnostics().get("retrieved")).isEqualTo(0);
        verify(retrieval, never()).search(anyString(), any(RetrievalQuery.class));
        assertThat(llm.lastRequest).isNotNull();
        assertThat(llm.lastRequest.task()).isEqualTo("free-style");
        assertThat(llm.lastRequest.attributes()).containsEntry("task", "free-answer");
        assertThat(llm.lastRequest.systemPrompt()).contains("свободном стиле");
        assertThat(llm.lastRequest.userPrompt()).contains("Привет, как дела?");
    }

    @Test
    @DisplayName("Вопрос по памяти по-прежнему ищет фрагменты и возвращает цитаты")
    void memoryQuestionUsesRetrievalAndCitations() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm("test-model", false, "Условия оплаты — 10000 рублей [1].", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Какие условия оплаты согласованы с ООО Ромашка?", 8);

        assertThat(response.answer()).isEqualTo("Условия оплаты — 10000 рублей [1].");
        assertThat(response.citations()).hasSize(1);
        assertThat(response.diagnostics())
                .containsEntry("mode", "memory")
                .containsEntry("retrieved", 1)
                .containsEntry("citations", 1)
                .containsEntry("fallback", false);
        verify(retrieval).search(anyString(), any(RetrievalQuery.class));
        assertThat(llm.lastRequest).isNotNull();
        assertThat(llm.lastRequest.task()).isEqualTo("answer-with-citations");
        assertThat(llm.lastRequest.userPrompt()).contains("ООО Ромашка");
    }

    @Test
    @DisplayName("Приветствие перед содержательным вопросом не отключает поиск по памяти")
    void greetingWithMemoryQuestionStillUsesRetrieval() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm("test-model", false, "Оплата — 10000 рублей [1].", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Привет! Какие условия оплаты согласованы с ООО Ромашка?", 8);

        verify(retrieval).search(anyString(), any(RetrievalQuery.class));
        assertThat(response.diagnostics()).containsEntry("mode", "memory");
        assertThat(response.citations()).hasSize(1);
        assertThat(llm.lastRequest.task()).isEqualTo("answer-with-citations");
    }

    @Test
    @DisplayName("Явный свободный стиль отвечает без поиска даже на общий вопрос")
    void explicitFreeStyleBypassesRetrieval() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm("test-model", false, "Конечно! Вот короткий анекдот…", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Расскажи короткий анекдот", 8, true);

        assertThat(response.answer()).contains("анекдот");
        assertThat(response.citations()).isEmpty();
        assertThat(response.diagnostics())
                .containsEntry("mode", "free")
                .containsEntry("freeStyleReason", "requested");
        verify(retrieval, never()).search(anyString(), any(RetrievalQuery.class));
        assertThat(llm.lastRequest).isNotNull();
        assertThat(llm.lastRequest.task()).isEqualTo("free-style");
        assertThat(llm.lastRequest.systemPrompt()).contains("Поиск по корпоративной памяти в этом режиме не выполняется");
    }

    @Test
    @DisplayName("Пустой результат поиска сохраняет прежний честный ответ без вызова LLM")
    void emptyRetrievalKeepsNoMemoryAnswer() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class)))
                .thenReturn(RetrievalResult.empty("Что написано в регламенте?"));
        StubLlm llm = new StubLlm("test-model", false, "не должен вызываться", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Что написано в регламенте?", 8);

        assertThat(response.answer()).startsWith("В корпоративной памяти пока недостаточно данных");
        assertThat(response.citations()).isEmpty();
        assertThat(response.diagnostics())
                .containsEntry("mode", "memory")
                .containsEntry("retrieved", 0)
                .containsEntry("fallback", true);
        assertThat(llm.lastRequest).isNull();
    }

    @Test
    @DisplayName("В детерминированном режиме приветствие всё равно получает дружелюбный ответ")
    void deterministicGreetingReturnsFriendlyReply() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm("deterministic-rules-v1", true, "не должен вызываться", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Привет, как дела?", 8);

        assertThat(response.answer()).contains("У меня всё хорошо").contains("Чем могу помочь");
        assertThat(response.deterministic()).isTrue();
        assertThat(response.citations()).isEmpty();
        assertThat(response.diagnostics()).containsEntry("mode", "free");
        verify(retrieval, never()).search(anyString(), any(RetrievalQuery.class));
        assertThat(llm.lastRequest).isNull();
    }

    @Test
    @DisplayName("Сбой LLM в свободном стиле даёт дружелюбный встроенный ответ")
    void freeStyleLlmFailureFallsBackGracefully() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm("test-model", false, null, new IllegalStateException("boom"));
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "Пока", 8);

        assertThat(response.answer()).contains("До встречи");
        assertThat(response.deterministic()).isTrue();
        assertThat(response.citations()).isEmpty();
        assertThat(response.diagnostics())
                .containsEntry("mode", "free")
                .containsEntry("fallback", true);
    }

    @Test
    @DisplayName("История диалога передаётся в LLM в свободном стиле без служебных ролей")
    void historyIsPassedToFreeStyleLlm() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm("test-model", false, "Вас зовут Алексей.", null);
        AskService service = new AskService(retrieval, llm, prompts);
        List<LlmPort.ChatMessage> history = List.of(
                new LlmPort.ChatMessage("system", "нельзя"),
                LlmPort.ChatMessage.user("Меня зовут Алексей"),
                LlmPort.ChatMessage.assistant("Приятно познакомиться, Алексей!"),
                LlmPort.ChatMessage.user("   "));

        AskResponse response = service.ask("t1", "Как меня зовут?", 8, true, history);

        assertThat(response.diagnostics()).containsEntry("historyMessages", 2);
        assertThat(llm.lastRequest).isNotNull();
        assertThat(llm.lastRequest.history()).containsExactly(
                LlmPort.ChatMessage.user("Меня зовут Алексей"),
                LlmPort.ChatMessage.assistant("Приятно познакомиться, Алексей!"));
    }

    @Test
    @DisplayName("Вопрос по памяти тоже получает историю диалога и сохраняет цитаты")
    void historyIsPassedToMemoryAnswerLlm() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm("test-model", false, "Оплата — 10000 рублей [1].", null);
        AskService service = new AskService(retrieval, llm, prompts);

        AskResponse response = service.ask("t1", "А какие сроки?", 8, false, List.of(
                LlmPort.ChatMessage.user("Какие условия оплаты с ООО Ромашка?"),
                LlmPort.ChatMessage.assistant("Оплата — 10000 рублей [1].")));

        assertThat(response.citations()).hasSize(1);
        assertThat(response.diagnostics()).containsEntry("historyMessages", 2);
        assertThat(llm.lastRequest.history()).hasSize(2);
    }

    @Test
    @DisplayName("Санитайзер истории оставляет только последние реплики в пределах лимита")
    void sanitizeHistoryKeepsNewestMessages() {
        List<LlmPort.ChatMessage> history = new java.util.ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            history.add(i % 2 == 0
                    ? LlmPort.ChatMessage.assistant("ответ " + i)
                    : LlmPort.ChatMessage.user("вопрос " + i));
        }

        List<LlmPort.ChatMessage> sanitized = AskService.sanitizeHistory(history);

        assertThat(sanitized).hasSize(12);
        assertThat(sanitized.get(0).content()).isEqualTo("вопрос 9");
        assertThat(sanitized.get(11).content()).isEqualTo("ответ 20");
    }

    @Test
    @DisplayName("Явная температура запроса применяется к ответу по памяти и свободному стилю")
    void explicitTemperatureOverridesPromptAndServerSettings() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm("test-model", false, "Ответ [1].", null);
        AskService service = new AskService(retrieval, llm, prompts, new AnswerTemperatureSettings(0.4));

        AskResponse memory = service.ask("t1", "Какие условия оплаты?", 8, false, List.of(), 1.1);
        assertThat(llm.lastRequest.temperature()).isEqualTo(1.1);
        assertThat(memory.diagnostics()).containsEntry("temperature", 1.1);

        AskResponse free = service.ask("t1", "Расскажи анекдот", 8, true, List.of(), 0.0);
        assertThat(llm.lastRequest.temperature()).isEqualTo(0.0);
        assertThat(free.diagnostics()).containsEntry("temperature", 0.0);
    }

    @Test
    @DisplayName("Общая настройка температуры перекрывает значения промптов")
    void serverTemperatureOverridesPromptDefaults() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm("test-model", false, "Ответ [1].", null);
        AskService service = new AskService(retrieval, llm, prompts, new AnswerTemperatureSettings(0.25));

        AskResponse memory = service.ask("t1", "Какие условия оплаты?", 8);
        assertThat(llm.lastRequest.temperature()).isEqualTo(0.25);
        assertThat(memory.diagnostics()).containsEntry("temperature", 0.25);

        AskResponse free = service.ask("t1", "Расскажи анекдот", 8, true);
        assertThat(llm.lastRequest.temperature()).isEqualTo(0.25);
        assertThat(free.diagnostics()).containsEntry("temperature", 0.25);
    }

    @Test
    @DisplayName("Без явной настройки температуры сохраняются значения промптов")
    void promptTemperaturesAreUsedWhenServerSettingIsEmpty() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm("test-model", false, "Ответ [1].", null);
        AskService service = new AskService(retrieval, llm, prompts);

        service.ask("t1", "Какие условия оплаты?", 8);
        assertThat(llm.lastRequest.temperature()).isEqualTo(0.3);

        service.ask("t1", "Расскажи анекдот", 8, true);
        assertThat(llm.lastRequest.temperature()).isEqualTo(0.7);
    }

    @Test
    @DisplayName("Температура вне диапазона 0.0–2.0 отклоняется до вызова LLM")
    void invalidTemperatureIsRejected() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm("test-model", false, "не должен вызываться", null);
        AskService service = new AskService(retrieval, llm, prompts);

        assertThatThrownBy(() -> service.ask("t1", "Привет", 8, false, List.of(), -0.1))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("от 0.0 до 2.0");
        assertThatThrownBy(() -> service.ask("t1", "Привет", 8, false, List.of(), 2.1))
                .isInstanceOf(MemoryException.class)
                .hasMessageContaining("от 0.0 до 2.0");
        assertThat(llm.lastRequest).isNull();
        verify(retrieval, never()).search(anyString(), any(RetrievalQuery.class));
    }

    @Test
    @DisplayName("Классификатор отличает светскую беседу от вопросов по памяти")
    void detectsSmallTalkOnlyForConversationalPhrases() {
        assertThat(AskService.isSmallTalk("Привет, как дела?")).isTrue();
        assertThat(AskService.isSmallTalk("Как у тебя дела сегодня?")).isTrue();
        assertThat(AskService.isSmallTalk("Спасибо большое!")).isTrue();
        assertThat(AskService.isSmallTalk("Кто ты?")).isTrue();
        assertThat(AskService.isSmallTalk("Пока")).isTrue();
        assertThat(AskService.isSmallTalk("Привет! Какие условия оплаты с ООО Ромашка?")).isFalse();
        assertThat(AskService.isSmallTalk("Как дела у ООО Ромашка?")).isFalse();
        assertThat(AskService.isSmallTalk("Какие условия оплаты?")).isFalse();
    }

    private static RetrievalResult withOneItem() {
        RetrievedItem item = new RetrievedItem(
                RetrievalItemType.CONTENT,
                "content:1",
                "Договор с ООО Ромашка",
                "Условия оплаты: 10000 рублей в течение 5 дней.",
                0.9,
                "src-1",
                "content-1",
                "раздел 3",
                "Условия оплаты: 10000 рублей.",
                Map.of("text", 0.9));
        return new RetrievalResult(
                "запрос",
                List.of(item),
                Instant.now(),
                Map.of("vector", 0, "text", 1, "graph", 0));
    }

    private static final class StubLlm implements LlmPort {

        private final String model;
        private final boolean deterministic;
        private final String content;
        private final RuntimeException failure;
        private LlmRequest lastRequest;

        private StubLlm(String model, boolean deterministic, String content, RuntimeException failure) {
            this.model = model;
            this.deterministic = deterministic;
            this.content = content;
            this.failure = failure;
        }

        @Override
        public String modelId() {
            return model;
        }

        @Override
        public boolean deterministic() {
            return deterministic;
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            lastRequest = request;
            if (failure != null) {
                throw failure;
            }
            return new LlmResponse(content, model, null, null, 1, deterministic);
        }
    }
}
