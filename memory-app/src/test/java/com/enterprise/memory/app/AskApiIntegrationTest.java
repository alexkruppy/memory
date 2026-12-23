package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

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
}
