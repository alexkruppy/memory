package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** REST-контракт озвучки ответов: TTS-эндпоинт и информация в /api/v1/meta. */
@SpringBootTest
@AutoConfigureMockMvc
class TtsApiIntegrationTest {

    private static final String KEY = "dev-key";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("TTS возвращает валидный WAV и заголовки провайдера")
    void synthesizeReturnsWav() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/tts")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Привет, это проверка озвучки\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("audio/wav")))
                .andExpect(header().string("X-TTS-Provider", "fixture"))
                .andExpect(header().string("X-TTS-Voice", "fixture"))
                .andReturn();

        byte[] wav = result.getResponse().getContentAsByteArray();
        assertThat(wav.length).isGreaterThan(44);
        assertThat(new String(wav, 0, 4, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("RIFF");
        assertThat(new String(wav, 8, 4, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("WAVE");
    }

    @Test
    @DisplayName("Пустой текст для озвучки даёт 400 VALIDATION_FAILED")
    void emptyTextRejected() throws Exception {
        mockMvc.perform(post("/api/v1/tts")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("Метаданные приложения содержат настроенный TTS-провайдер")
    void metaContainsTtsInfo() throws Exception {
        mockMvc.perform(get("/api/v1/meta").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tts.provider").value("fixture"))
                .andExpect(jsonPath("$.tts.model").value("fixture"))
                .andExpect(jsonPath("$.tts.voice").value("fixture"));
    }
}
