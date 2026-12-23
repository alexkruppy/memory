package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import static org.hamcrest.Matchers.containsString;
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
                .andExpect(jsonPath("$.diagnostics.freeStyleReason").value("requested"));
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
}
