package com.enterprise.memory.app;

import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.knowledge.ontology.Ontology;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class EntityResolutionApiIntegrationTest {

    private static final String KEY = "demo-key";
    private static final String TENANT = "demo";
    private static final Instant T0 = Instant.parse("2026-02-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KnowledgeRepository repository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Ontology ontology;

    @Test
    @DisplayName("GET /api/v1/ontology отдаёт классы, термины и связи")
    void ontologyEndpointDescribesOntology() throws Exception {
        mockMvc.perform(get("/api/v1/ontology").header("X-API-Key", "dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").isNotEmpty())
                .andExpect(jsonPath("$.classes[*].id", hasItem("FISH")))
                .andExpect(jsonPath("$.terms[*].canonical", hasItem("карась")))
                .andExpect(jsonPath("$.relations[*].id", hasItem("RELATED_TO")));
    }

    @Test
    @DisplayName("Сканирование и подтверждение дубля через API объединяет «карсь» в «карась»")
    void scanAndApproveMergesOntologyDuplicate() throws Exception {
        MemoryEntity target = new MemoryEntity("api-carass", TENANT, "карась", "карась",
                EntityKind.PRODUCT, Set.of(), ontology.metadata("FISH", "карась"), 0.9,
                "src-carass", T0, List.of());
        MemoryEntity source = new MemoryEntity("api-karss", TENANT, "карсь", "карсь",
                EntityKind.OTHER, Set.of(), ontology.metadata("FISH", "карась"), 0.7,
                "src-karss", T0.plusSeconds(60), List.of());
        repository.saveEntities(TENANT, List.of(target, source));

        mockMvc.perform(post("/api/v1/knowledge/merge-candidates/scan").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.candidatesFound", greaterThanOrEqualTo(1)));

        MvcResult pendingResult = mockMvc.perform(get("/api/v1/knowledge/merge-candidates")
                        .param("status", EntityMergeCandidate.PENDING)
                        .header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode pending = objectMapper.readTree(pendingResult.getResponse().getContentAsString());
        String candidateId = null;
        for (JsonNode candidate : pending) {
            if ("api-karss".equals(candidate.path("sourceEntityId").asText())
                    && "api-carass".equals(candidate.path("targetEntityId").asText())) {
                candidateId = candidate.path("id").asText();
                break;
            }
        }
        assertThat(candidateId).isNotBlank();

        mockMvc.perform(post("/api/v1/knowledge/merge-candidates/{id}/approve", candidateId)
                        .header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(EntityMergeCandidate.MERGED));

        mockMvc.perform(get("/api/v1/knowledge/entities/api-carass").header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("карась"))
                .andExpect(jsonPath("$.kind").value("PRODUCT"))
                .andExpect(jsonPath("$.aliases", hasItem("карсь")))
                .andExpect(jsonPath("$.attributes.ontologyClass").value("FISH"));
        mockMvc.perform(get("/api/v1/knowledge/entities/api-karss").header("X-API-Key", KEY))
                .andExpect(status().isNotFound());
        assertThat(repository.findEntity(TENANT, "api-karss")).isEmpty();
        assertThat(repository.findEntityAliases(TENANT, "карсь"))
                .extracting("entityId").contains("api-carass");
    }

    @Test
    @DisplayName("Прямое объединение через API переносит исходную сущность в целевую")
    void directMergeEndpointMergesEntities() throws Exception {
        MemoryEntity target = new MemoryEntity("api-direct-target", TENANT, "Целевая сущность", "целевая сущность",
                EntityKind.ORGANIZATION, Set.of(), Map.of(), 0.8, "src-target", T0, List.of());
        MemoryEntity source = new MemoryEntity("api-direct-source", TENANT, "Исходная сущность", "исходная сущность",
                EntityKind.OTHER, Set.of(), Map.of(), 0.7, "src-source", T0.plusSeconds(30), List.of());
        repository.saveEntities(TENANT, List.of(target, source));

        mockMvc.perform(post("/api/v1/knowledge/entities/api-direct-source/merge/api-direct-target")
                        .header("X-API-Key", KEY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merged").value(true))
                .andExpect(jsonPath("$.entity.id").value("api-direct-target"))
                .andExpect(jsonPath("$.entity.aliases", hasItem("Исходная сущность")));

        assertThat(repository.findEntity(TENANT, "api-direct-source")).isEmpty();
        assertThat(repository.findEntity(TENANT, "api-direct-target")).isPresent();
    }
}
