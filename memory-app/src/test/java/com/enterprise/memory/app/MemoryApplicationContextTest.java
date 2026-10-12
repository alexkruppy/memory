package com.enterprise.memory.app;

import com.enterprise.memory.contract.ContractAgent;
import com.enterprise.memory.orchestrator.PipelineOrchestrator;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import com.enterprise.memory.app.service.VoiceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Контекст приложения: все модули связываются, Flyway применяет общую схему,
 * безопасность пропускает public-эндпоинты и требует API-ключ для бизнес-API.
 */
@SpringBootTest
@AutoConfigureMockMvc
class MemoryApplicationContextTest {

    @Autowired
    private ApplicationContext ctx;

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Контекст поднимается и ключевые сервисы связаны")
    void contextLoads() {
        assertThat(ctx.getBean(PipelineOrchestrator.class)).isNotNull();
        assertThat(ctx.getBean(ContractAgent.class)).isNotNull();
        assertThat(ctx.getBean(HybridRetrievalService.class)).isNotNull();
        assertThat(ctx.getBean(VoiceService.class)).isNotNull();
    }

    @Test
    @DisplayName("Health публичен и возвращает UP")
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    @DisplayName("Без API-ключа бизнес-эндпоинт отклоняется с 401")
    void missingKeyRejected() throws Exception {
        mockMvc.perform(get("/api/v1/content"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Неверный API-ключ отклоняется с 401")
    void wrongKeyRejected() throws Exception {
        mockMvc.perform(get("/api/v1/content").header("X-API-Key", "not-a-real-key"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("С действующим ключом запрос проходит в свой тенант")
    void validKeyAccepted() throws Exception {
        mockMvc.perform(get("/api/v1/content").header("X-API-Key", "dev-key"))
                .andExpect(status().isOk());
    }
}