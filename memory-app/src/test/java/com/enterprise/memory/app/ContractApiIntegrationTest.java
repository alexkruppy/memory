package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Сквозной сценарий REST: конвейер принимает контент → извлекает факты → собирает
 * черновик с цитатами и ссылками на источник. Отдельно проверяется повторное
 * составление черновика из уже проиндексированной памяти.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ContractApiIntegrationTest {

    private static final String KEY = "dev-key";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Конвейер: контент → факты памяти → черновик с ценой и цитатами")
    void pipelineSeedsKnowledgeAndDraft() throws Exception {
        String body = mockMvc.perform(pipeline("src-45"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.contractDraft.title").value("Договор поставки № 45"))
                .andExpect(jsonPath("$.contractDraft.parties[?(@ == 'ООО «Вектор»')]").isNotEmpty())
                .andExpect(jsonPath("$.contractDraft.sections[?(@.body =~ /.*150 000.*/)]").isNotEmpty())
                .andExpect(jsonPath("$.contractDraft.sources[?(@.sourceId == 'src-45')]").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        String contentId = com.jayway.jsonpath.JsonPath.read(body, "$.contentId");

        mockMvc.perform(get("/api/v1/knowledge/facts").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.kind=='AMOUNT')]").isNotEmpty());

        mockMvc.perform(get("/api/v1/content/{id}", contentId).header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceId").value("src-45"));
    }

    @Test
    @DisplayName("Поиск по проиндексированной памяти возвращает контент и факты")
    void searchReturnsItems() throws Exception {
        mockMvc.perform(pipeline("src-46"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/search")
                        .header("X-API-Key", KEY)
                        .param("q", "поставка ООО «Вектор» 150 000")
                        .param("topK", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isNotEmpty())
                .andExpect(jsonPath("$.diagnostics").isNotEmpty());
    }

    @Test
    @DisplayName("Повторное составление черновика из проиндексированной памяти")
    void draftFromIndexedMemory() throws Exception {
        mockMvc.perform(pipeline("src-47"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/contract/draft")
                        .header("X-API-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Договор поставки № 47","contractType":"поставка",
                                 "counterparty":"ООО «Вектор»",
                                 "instructions":"Подготовить проект к подписанию",
                                 "requiredSections":[],"topK":10}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Договор поставки № 47"))
                .andExpect(jsonPath("$.parties[?(@ == 'ООО «Вектор»')]").isNotEmpty())
                .andExpect(jsonPath("$.sections[?(@.body =~ /.*150 000.*/)]").isNotEmpty());

        mockMvc.perform(get("/api/v1/contract/drafts").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.contractType == 'поставка')]").isNotEmpty());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder pipeline(String sourceId) {
        return post("/api/v1/pipeline")
                .header("X-API-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "sourceId":"%s",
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
                        """.formatted(sourceId, json(TestContractText.CONTRACT)));
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}