package com.enterprise.memory.app;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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

    /** Готовый черновик для проверки экспорта (без обращения к БД). */
    private static final String DRAFT_JSON = """
            {"title":"Договор поставки № 45","contractType":"поставка","parties":["ООО «Вектор»"],
             "sections":[{"heading":"Цена и порядок расчётов","body":"Стоимость 150 000 рублей.",
               "citations":[{"factId":"f1","sourceId":"src-45","locator":"стр. 2","quote":"стоимость 150 000 рублей"}],
               "factIds":["f1"]}],
             "sources":[{"sourceId":"src-45","contentId":"c-1","type":"DOCUMENT","title":"Договор поставки.pdf"}],
             "status":"DRAFT","model":"gigachat:GigaChat-2",
             "generatedAt":"2026-01-02T03:04:05Z","warnings":[]}
            """;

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

    @Test
    @DisplayName("Экспорт черновика в DOCX: файл-вложение")
    void exportDraftAsDocx() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/contract/export")
                        .header("X-API-Key", KEY)
                        .param("format", "docx")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DRAFT_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .andReturn();

        byte[] body = result.getResponse().getContentAsByteArray();
        assertThat(body).isNotEmpty();
        assertThat(body[0]).isEqualTo((byte) 'P');
        assertThat(body[1]).isEqualTo((byte) 'K');
    }

    @Test
    @DisplayName("Экспорт черновика в PDF: файл-вложение")
    void exportDraftAsPdf() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/contract/export")
                        .header("X-API-Key", KEY)
                        .param("format", "pdf")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DRAFT_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andReturn();

        byte[] body = result.getResponse().getContentAsByteArray();
        assertThat(new String(body, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
    }

    @Test
    @DisplayName("Экспорт черновика в Markdown: текстовое вложение")
    void exportDraftAsMarkdown() throws Exception {
        mockMvc.perform(post("/api/v1/contract/export")
                        .header("X-API-Key", KEY)
                        .param("format", "md")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DRAFT_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/markdown")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("Приложение. Источники и цитаты")));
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