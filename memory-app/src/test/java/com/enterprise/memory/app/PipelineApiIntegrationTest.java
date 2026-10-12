package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Сквозной конвейер через REST: принять → понять → запомнить → черновик. */
@SpringBootTest
@AutoConfigureMockMvc
class PipelineApiIntegrationTest {

    private static final String KEY = "dev-key";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("POST /api/v1/pipeline завершает все шаги и собирает черновик")
    void pipelineCompletes() throws Exception {
        mockMvc.perform(post("/api/v1/pipeline")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceId":"pl-1",
                                  "title":"Договор поставки",
                                  "text":%s,
                                  "persist":true,
                                  "buildContract":true,
                                  "contract":{
                                    "title":"Договор поставки № 45",
                                    "contractType":"поставка",
                                    "counterparty":"ООО «Вектор»",
                                    "instructions":"Подготовить проект к подписанию",
                                    "topK":10
                                  }
                                }
                                """.formatted(json(TestContractText.CONTRACT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.errors").isEmpty())
                .andExpect(jsonPath("$.contentId").isNotEmpty())
                .andExpect(jsonPath("$.steps[?(@.status == 'COMPLETED')].status").isNotEmpty())
                .andExpect(jsonPath("$.contractDraft.sections[?(@.body =~ /.*150 000.*/)]").isNotEmpty())
                .andExpect(jsonPath("$.extractionSummary.persistedFacts").isNumber());
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}