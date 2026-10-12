package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Голосовой канал: распознавание (fixture) и «голос → черновик договора». */
@SpringBootTest
@AutoConfigureMockMvc
class VoiceApiIntegrationTest {

    private static final String KEY = "dev-key";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Распознавание речи через fixture-провайдер")
    void transcribe() throws Exception {
        MockMultipartFile audio = new MockMultipartFile("file", "voice.webm", "audio/webm",
                "stub".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/voice/transcribe")
                        .file(audio)
                        .header("X-API-Key", KEY)
                        .param("sourceId", "voice-1")
                        .param("transcript", "ООО «Ромашка» оплатит 150 000 рублей по договору"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString("150 000")))
                .andExpect(jsonPath("$.contentId").isNotEmpty());
    }

    @Test
    @DisplayName("Голос → черновик: конвейер принимает расшифровку и собирает договор")
    void voiceToContract() throws Exception {
        mockMvc.perform(post("/api/v1/voice/contract")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceId":"voice-2",
                                  "text":%s,
                                  "contract":{
                                    "title":"Договор поставки № 45",
                                    "contractType":"поставка",
                                    "counterparty":"ООО «Вектор»",
                                    "topK":10
                                  }
                                }
                                """.formatted(json(TestContractText.CONTRACT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.contractDraft.title").value("Договор поставки № 45"))
                .andExpect(jsonPath("$.contractDraft.sections[?(@.body =~ /.*150 000.*/)]").isNotEmpty());
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}