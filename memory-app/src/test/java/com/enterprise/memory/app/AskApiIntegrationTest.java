package com.enterprise.memory.app;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST-контракт /api/v1/ask: обычный ответ по памяти и свободный стиль. */
@SpringBootTest
@AutoConfigureMockMvc
class AskApiIntegrationTest {

    private static final String KEY = "dev-key";

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void clearConversationContexts() throws Exception {
        for (String mode : new String[]{"free", "memory"}) {
            mockMvc.perform(delete("/api/v1/ask/history")
                            .header("X-API-Key", KEY)
                            .param("mode", mode))
                    .andExpect(status().isNoContent());
        }
    }

    @Test
    @DisplayName("Приветствие автоматически получает свободный ответ без цитат")
    void greetingReturnsFreeStyleAnswer() throws Exception {
        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Привет, как дела?","topK":8}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(containsString("У меня всё хорошо")))
                .andExpect(jsonPath("$.citations").isEmpty())
                .andExpect(jsonPath("$.diagnostics.mode").value("free"))
                .andExpect(jsonPath("$.diagnostics.freeStyle").value(true))
                .andExpect(jsonPath("$.diagnostics.freeStyleReason").value("smalltalk"));
    }

    @Test
    @DisplayName("Явный freeStyle=true включает свободный ответ для общего вопроса")
    void explicitFreeStyleRequestReturnsFreeAnswer() throws Exception {
        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Расскажи короткий анекдот","topK":8,"freeStyle":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(containsString("Я готов помочь")))
                .andExpect(jsonPath("$.citations").isEmpty())
                .andExpect(jsonPath("$.diagnostics.mode").value("free"))
                .andExpect(jsonPath("$.diagnostics.freeStyleReason").value("requested"))
                .andExpect(jsonPath("$.diagnostics.contextMode").value("free"));
    }

    @Test
    @DisplayName("Контексты свободного стиля и поиска по памяти сохраняются отдельно")
    void freeAndMemoryContextsArePersistedSeparately() throws Exception {
        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Меня зовут Алексей","topK":8,"freeStyle":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.contextMode").value("free"))
                .andExpect(jsonPath("$.diagnostics.historySaved").value(true))
                .andExpect(jsonPath("$.diagnostics.historyMessages").value(0));

        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "free"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("free"))
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[0].content").value("Меня зовут Алексей"));

        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages").isEmpty());

        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Как меня зовут?","topK":8,"freeStyle":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.contextMode").value("free"))
                .andExpect(jsonPath("$.diagnostics.historyMessages").value(2));

        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Какие условия оплаты?","topK":8,"freeStyle":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.contextMode").value("memory"))
                .andExpect(jsonPath("$.diagnostics.historyMessages").value(0));

        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"А какие сроки?","topK":8,"freeStyle":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.contextMode").value("memory"))
                .andExpect(jsonPath("$.diagnostics.historyMessages").value(2));

        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "free"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(4));
        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(4));

        mockMvc.perform(delete("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "free"))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "free"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages").isEmpty());
        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(4));
    }

    @Test
    @DisplayName("Неизвестный режим контекста отклоняется")
    void unknownHistoryModeIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/ask/history")
                        .header("X-API-Key", KEY)
                        .param("mode", "unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("API принимает историю диалога и сообщает, сколько реплик ушло в LLM")
    void historyIsAccepted() throws Exception {
        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "question":"Как меня зовут?",
                                  "topK":8,
                                  "freeStyle":true,
                                  "history":[
                                    {"role":"user","content":"Меня зовут Алексей"},
                                    {"role":"assistant","content":"Приятно познакомиться, Алексей!"},
                                    {"role":"system","content":"служебная реплика игнорируется"}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.mode").value("free"))
                .andExpect(jsonPath("$.diagnostics.historyMessages").value(2));
    }

    @Test
    @DisplayName("Голосовой вопрос распознаётся и сразу отвечает без сохранения аудио в память")
    void voiceQuestionIsTranscribedAndAnswered() throws Exception {
        MockMultipartFile audio = new MockMultipartFile("file", "question.webm", "audio/webm",
                "Привет, как дела?".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/ask/voice")
                        .file(audio)
                        .header("X-API-Key", KEY)
                        .param("topK", "8")
                        .param("language", "ru")
                        .param("history", "[{\"role\":\"user\",\"content\":\"Здравствуй\"}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").value("Привет, как дела?"))
                .andExpect(jsonPath("$.answer").value(containsString("У меня всё хорошо")))
                .andExpect(jsonPath("$.citations").isEmpty())
                .andExpect(jsonPath("$.diagnostics.mode").value("free"))
                .andExpect(jsonPath("$.diagnostics.input").value("voice"))
                .andExpect(jsonPath("$.diagnostics.stt").value("fixture-transcription"))
                .andExpect(jsonPath("$.diagnostics.historyMessages").value(1));
    }

    @Test
    @DisplayName("API принимает температуру ответа и возвращает её в диагностике")
    void temperatureIsAcceptedAndReported() throws Exception {
        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Расскажи что-нибудь","topK":8,"freeStyle":true,"temperature":1.2}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.temperature").value(1.2));
    }

    @Test
    @DisplayName("Температура вне диапазона 0.0–2.0 отклоняется API")
    void temperatureOutOfRangeIsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/ask")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"question":"Расскажи что-нибудь","topK":8,"freeStyle":true,"temperature":2.5}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        MockMultipartFile audio = new MockMultipartFile("file", "question.webm", "audio/webm",
                "Привет".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/ask/voice")
                        .file(audio)
                        .header("X-API-Key", KEY)
                        .param("temperature", "-0.1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("Голосовой вопрос передаёт температуру в ответ LLM")
    void voiceQuestionAcceptsTemperature() throws Exception {
        MockMultipartFile audio = new MockMultipartFile("file", "question.webm", "audio/webm",
                "Привет, как дела?".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/ask/voice")
                        .file(audio)
                        .header("X-API-Key", KEY)
                        .param("topK", "8")
                        .param("temperature", "0.4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.diagnostics.temperature").value(0.4));
    }

    @Test
    @DisplayName("Метаданные сообщают диапазон и действующие температуры ответов")
    void metaExposesAnswerTemperatureSettings() throws Exception {
        mockMvc.perform(get("/api/v1/meta")
                        .header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.llm.temperature.source").value("prompt"))
                .andExpect(jsonPath("$.llm.temperature.memory").value(0.3))
                .andExpect(jsonPath("$.llm.temperature.free").value(0.7))
                .andExpect(jsonPath("$.llm.temperature.min").value(0.0))
                .andExpect(jsonPath("$.llm.temperature.max").value(2.0));
    }
}
