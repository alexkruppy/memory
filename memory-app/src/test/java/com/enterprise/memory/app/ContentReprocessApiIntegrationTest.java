package com.enterprise.memory.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ContentReprocessApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("Existing stored content can be reprocessed without re-upload")
    void reprocessStoredContent() throws Exception {
        String body = """
                {"sourceId":"api-reprocess-source","title":"Reprocess note",
                 "text":"Elk lives in the forest near the river.","language":"en"}
                """;
        MvcResult created = mockMvc.perform(post("/api/v1/content")
                        .header("X-API-Key", "dev-key")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode content = objectMapper.readTree(created.getResponse().getContentAsString());
        String contentId = content.path("contentId").asText();
        assertThat(contentId).isNotBlank();

        mockMvc.perform(post("/api/v1/content/{contentId}/reprocess", contentId)
                        .header("X-API-Key", "dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentId").value(contentId))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }
}
