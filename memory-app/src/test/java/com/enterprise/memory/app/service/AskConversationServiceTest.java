package com.enterprise.memory.app.service;

import com.enterprise.memory.ai.prompt.PromptLibrary;
import com.enterprise.memory.app.api.dto.AskHistoryResponse;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.app.conversation.InMemoryAskConversationStore;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AskConversationServiceTest {

    private static final String ANSWER = "ответ модели";

    @Test
    @DisplayName("У свободного стиля и поиска по памяти независимые сохраняемые контексты")
    void keepsSeparateContextsPerModeAndActor() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search(anyString(), any(RetrievalQuery.class))).thenReturn(withOneItem());
        StubLlm llm = new StubLlm();
        AskService askService = new AskService(retrieval, llm, new PromptLibrary());
        InMemoryAskConversationStore store = new InMemoryAskConversationStore();
        AskConversationService service = new AskConversationService(askService, store);

        AskResponse freeFirst = service.ask("t1", "alice", "Меня зовут Алексей", 8, true, List.of());
        assertThat(freeFirst.diagnostics())
                .containsEntry("contextMode", "free")
                .containsEntry("historyMessages", 0)
                .containsEntry("historySaved", true);

        AskResponse memoryFirst = service.ask("t1", "alice", "Какие условия оплаты?", 8, false, List.of());
        assertThat(memoryFirst.diagnostics())
                .containsEntry("contextMode", "memory")
                .containsEntry("historyMessages", 0);
        assertThat(llm.lastRequest.history()).isEmpty();

        AskResponse freeSecond = service.ask("t1", "alice", "Как меня зовут?", 8, true, List.of());
        assertThat(freeSecond.diagnostics())
                .containsEntry("contextMode", "free")
                .containsEntry("historyMessages", 2);
        assertThat(llm.lastRequest.history()).containsExactly(
                LlmPort.ChatMessage.user("Меня зовут Алексей"),
                LlmPort.ChatMessage.assistant(ANSWER));

        AskResponse memorySecond = service.ask("t1", "alice", "А какие сроки?", 8, false, List.of());
        assertThat(memorySecond.diagnostics())
                .containsEntry("contextMode", "memory")
                .containsEntry("historyMessages", 2);
        assertThat(llm.lastRequest.history()).containsExactly(
                LlmPort.ChatMessage.user("Какие условия оплаты?"),
                LlmPort.ChatMessage.assistant(ANSWER));

        AskResponse otherActor = service.ask("t1", "bob", "Как меня зовут?", 8, true, List.of());
        assertThat(otherActor.diagnostics()).containsEntry("historyMessages", 0);
        assertThat(llm.lastRequest.history()).isEmpty();

        AskHistoryResponse freeHistory = service.history("t1", "alice", "free");
        AskHistoryResponse memoryHistory = service.history("t1", "alice", "memory");
        assertThat(freeHistory.messages()).hasSize(4);
        assertThat(memoryHistory.messages()).hasSize(4);
        assertThat(freeHistory.messages().get(0).content()).isEqualTo("Меня зовут Алексей");
        assertThat(memoryHistory.messages().get(0).content()).isEqualTo("Какие условия оплаты?");

        assertThat(service.clear("t1", "alice", "free")).isEqualTo(4);
        assertThat(service.history("t1", "alice", "free").messages()).isEmpty();
        assertThat(service.history("t1", "alice", "memory").messages()).hasSize(4);
    }

    @Test
    @DisplayName("Явная история клиента заменяет сохранённый контекст только своего режима")
    void explicitHistoryOverridesAndReplacesStoredMode() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        StubLlm llm = new StubLlm();
        AskService askService = new AskService(retrieval, llm, new PromptLibrary());
        AskConversationService service = new AskConversationService(
                askService, new InMemoryAskConversationStore());

        service.ask("t1", "alice", "Первый вопрос", 8, true, List.of());
        AskResponse response = service.ask("t1", "alice", "Новый вопрос", 8, true, List.of(
                LlmPort.ChatMessage.user("Старый вопрос"),
                LlmPort.ChatMessage.assistant("Старый ответ")));

        assertThat(response.diagnostics()).containsEntry("historyMessages", 2);
        assertThat(service.history("t1", "alice", "free").messages())
                .extracting(AskHistoryResponse.Message::content)
                .containsExactly("Старый вопрос", "Старый ответ", "Новый вопрос", ANSWER);
        assertThat(service.history("t1", "alice", "memory").messages()).isEmpty();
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

        private LlmRequest lastRequest;

        @Override
        public String modelId() {
            return "test-model";
        }

        @Override
        public boolean deterministic() {
            return false;
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            lastRequest = request;
            return new LlmResponse(ANSWER, "test-model", null, null, 1, false);
        }
    }
}
