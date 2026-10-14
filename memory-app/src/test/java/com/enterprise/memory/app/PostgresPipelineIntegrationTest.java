package com.enterprise.memory.app;

import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityRelation;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.model.MemoryFact;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.Ids;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.neo4j.Neo4jContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Интеграционные тесты реляционного режима с реальными БД:
 * PostgreSQL + pgvector и Neo4j (граф знаний) — все в Docker-контейнерах.
 *
 * <p>Требуется Docker. Без Docker весь класс автоматически пропускается
 * ({@code disabledWithoutDocker = true}) — Spring-контекст при этом не поднимается,
 * поэтому локальная сборка без Docker остаётся зелёной.</p>
 *
 * <p>Помечен тегом {@code integration}; запуск только этих тестов:
 * {@code mvn -pl memory-app test -Dgroups=integration -Dsurefire.excludedGroups=}.</p>
 */
@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "memory.store.graph=neo4j")
@AutoConfigureMockMvc
@ActiveProfiles("docker")
class PostgresPipelineIntegrationTest {

    private static final String TENANT = "t1";
    private static final String API_KEY = "dev-key";

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg16"))
                    .withDatabaseName("memory")
                    .withUsername("memory")
                    .withPassword("memory");

    @Container
    static final Neo4jContainer NEO4J =
            new Neo4jContainer("neo4j:5-community").withAdminPassword("memory123");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.neo4j.uri", NEO4J::getBoltUrl);
        registry.add("spring.neo4j.authentication.username", () -> "neo4j");
        registry.add("spring.neo4j.authentication.password", NEO4J::getAdminPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ContentRepository contents;

    @Autowired
    private KnowledgeRepository knowledge;

    @Autowired
    private GraphPort graph;

    @Test
    @DisplayName("Сквозной конвейер на PostgreSQL+pgvector+Neo4j: контент, знания, векторы, граф и черновик в БД")
    void pipelinePersistsEverythingToRealDatabases() throws Exception {
        String contentId = runPipeline("pg-e2e");

        assertThat(count("memory_content", "tenant_id = '%s' AND source_id = 'pg-e2e'".formatted(TENANT)))
                .isEqualTo(1);
        assertThat(count("memory_entity", "tenant_id = '%s'".formatted(TENANT))).isPositive();
        assertThat(count("memory_fact", "tenant_id = '%s'".formatted(TENANT))).isPositive();
        assertThat(count("memory_relation", "tenant_id = '%s'".formatted(TENANT))).isPositive();
        assertThat(count("memory_draft", "tenant_id = '%s'".formatted(TENANT))).isPositive();
        assertThat(count("memory_audit_event",
                "tenant_id = '%s' AND action = 'PIPELINE_RUN'".formatted(TENANT))).isPositive();

        Integer vectors = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM memory_vector WHERE tenant_id = ? AND content_id = ?",
                Integer.class, TENANT, contentId);
        assertThat(vectors).isPositive();

        Integer dimensions = jdbcTemplate.queryForObject(
                "SELECT vector_dims(embedding) FROM memory_vector WHERE content_id = ? LIMIT 1",
                Integer.class, contentId);
        assertThat(dimensions).isEqualTo(384);

        Double selfScore = jdbcTemplate.queryForObject(
                "SELECT 1 - (embedding <=> embedding) FROM memory_vector WHERE content_id = ? LIMIT 1",
                Double.class, contentId);
        assertThat(selfScore).isCloseTo(1.0, within(1e-6));

        // Граф знаний действительно записан в Neo4j.
        assertThat(graph.countRelations(TENANT)).isPositive();
        assertThat(graph.relations(TENANT, firstEntityId())).isNotEmpty();
    }

    @Test
    @DisplayName("Neo4j: round-trip сущностей, связей, соседей и тенантная изоляция")
    void neo4jGraphRoundTrip() {
        String tenant = "it-graph";
        MemoryEntity romashka = new MemoryEntity(
                Ids.deterministic("graph-romashka"), tenant, "ООО «Ромашка»", "ооо ромашка",
                EntityKind.ORGANIZATION, Set.of("Ромашка"), Map.of(), 0.9, "g-src",
                Instant.parse("2026-02-01T10:00:00Z"), List.of());
        MemoryEntity vector = new MemoryEntity(
                Ids.deterministic("graph-vector"), tenant, "ООО «Вектор»", "ооо вектор",
                EntityKind.ORGANIZATION, Set.of("Вектор"), Map.of(), 0.9, "g-src",
                Instant.parse("2026-02-01T10:00:00Z"), List.of());
        graph.upsertEntity(tenant, romashka);
        graph.upsertEntity(tenant, vector);
        graph.upsertRelation(tenant, new EntityRelation(
                Ids.deterministic("graph-rel"), tenant, romashka.id(), romashka.name(),
                vector.id(), vector.name(), RelationKind.PARTY_TO, 0.8,
                List.of(), Instant.parse("2026-02-01T10:00:00Z")));

        assertThat(graph.countRelations(tenant)).isEqualTo(1);
        assertThat(graph.neighbors(tenant, romashka.id(), 1)).containsExactly(vector.id());
        assertThat(graph.relations(tenant, romashka.id()))
                .hasSize(1)
                .first().satisfies(rel -> {
                    assertThat(rel.kind()).isEqualTo(RelationKind.PARTY_TO);
                    assertThat(rel.toEntityId()).isEqualTo(vector.id());
                });

        // Другой тенант не видит чужие узлы.
        assertThat(graph.countRelations("other-tenant")).isZero();
        assertThat(graph.neighbors("other-tenant", romashka.id(), 2)).isEmpty();

        graph.deleteAll(tenant);
        assertThat(graph.countRelations(tenant)).isZero();
        assertThat(graph.neighbors(tenant, romashka.id(), 2)).isEmpty();
    }

    @Test
    @DisplayName("JDBC-хранилища контента и знаний: round-trip на реальном PostgreSQL")
    void jdbcRepositoriesRoundTrip() {
        String tenant = "it-repo";
        String contentId = Ids.deterministic("repo-content");
        NormalizedContent content = new NormalizedContent(
                contentId, tenant, "repo-src", SourceType.DOCUMENT, "Договор поставки",
                "ООО «Ромашка» обязуется оплатить 150 000 рублей не позднее 30.06.2024.",
                "ru", Instant.parse("2026-02-01T10:00:00Z"),
                Map.of("origin", "it"), List.of(Segment.text(0, "фрагмент")));
        contents.save(content);

        assertThat(contents.find(tenant, contentId)).hasValueSatisfying(found -> {
            assertThat(found.title()).isEqualTo("Договор поставки");
            assertThat(found.sourceType()).isEqualTo(SourceType.DOCUMENT);
            assertThat(found.segments()).hasSize(1);
            assertThat(found.metadata()).containsEntry("origin", "it");
        });
        assertThat(contents.count(tenant)).isEqualTo(1);
        assertThat(contents.searchText(tenant, "Ромашка", 10)).hasSize(1);

        MemoryEntity entity = new MemoryEntity(
                Ids.deterministic("repo-entity"), tenant, "ООО «Ромашка»", "ооо ромашка",
                EntityKind.ORGANIZATION, Set.of("Ромашка"), Map.of("role", "заказчик"),
                0.9, "repo-src", Instant.parse("2026-02-01T10:00:00Z"), List.of());
        knowledge.saveEntities(tenant, List.of(entity));

        MemoryFact fact = new MemoryFact(
                Ids.deterministic("repo-fact"), tenant, entity.id(), entity.name(), "сумма",
                FactKind.AMOUNT, "150 000 рублей", null, "150000",
                Instant.parse("2026-01-01T00:00:00Z"), null, 0.85, "repo-src",
                Instant.parse("2026-02-01T10:00:00Z"), List.of());
        knowledge.saveFacts(tenant, List.of(fact));

        assertThat(knowledge.countEntities(tenant)).isEqualTo(1);
        assertThat(knowledge.countFacts(tenant)).isEqualTo(1);
        assertThat(knowledge.findEntity(tenant, entity.id())).isPresent();
        assertThat(knowledge.findFact(tenant, fact.id()))
                .hasValueSatisfying(found -> assertThat(found.value()).isEqualTo("150000"));
        assertThat(knowledge.findFactsBySubject(tenant, entity.id())).hasSize(1);
        assertThat(knowledge.findFactsBySource(tenant, "repo-src")).hasSize(1);
        assertThat(knowledge.searchFacts(tenant, "150 000", 10)).hasSize(1);
    }

    /**
     * Возвращает субъект первой связи: {@link com.enterprise.memory.domain.port.GraphPort#relations}
     * отдаёт только исходящие рёбра, поэтому произвольная сущность (прежний LIMIT 1 по
     * memory_entity) могла не иметь исходящих связей и давала ложный пустой результат.
     */
    private String firstEntityId() {
        return jdbcTemplate.queryForObject(
                "SELECT from_entity_id FROM memory_relation WHERE tenant_id = ? LIMIT 1",
                String.class, TENANT);
    }

    private String runPipeline(String sourceId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/pipeline")
                        .header("X-API-Key", API_KEY)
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
                                """.formatted(sourceId, json(TestContractText.CONTRACT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.errors").isEmpty())
                .andExpect(jsonPath("$.contentId").isNotEmpty())
                .andExpect(jsonPath("$.contractDraft.sections[?(@.body =~ /.*150 000.*/)]").isNotEmpty())
                .andExpect(jsonPath("$.contractDraft.sources").isNotEmpty())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.contentId");
    }

    private int count(String table, String where) {
        Integer value = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE " + where, Integer.class);
        return value == null ? 0 : value;
    }

    private static String json(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}