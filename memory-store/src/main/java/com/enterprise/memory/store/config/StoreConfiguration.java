package com.enterprise.memory.store.config;

import com.enterprise.memory.domain.port.AuditPort;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.port.DraftRepository;
import com.enterprise.memory.domain.port.GraphPort;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.port.VectorIndexPort;
import com.enterprise.memory.store.inmemory.InMemoryAuditLog;
import com.enterprise.memory.store.inmemory.InMemoryContentRepository;
import com.enterprise.memory.store.inmemory.InMemoryDraftRepository;
import com.enterprise.memory.store.inmemory.InMemoryGraph;
import com.enterprise.memory.store.inmemory.InMemoryKnowledgeRepository;
import com.enterprise.memory.store.inmemory.InMemoryVectorIndex;
import com.enterprise.memory.store.jdbc.JdbcAuditLog;
import com.enterprise.memory.store.jdbc.JdbcContentRepository;
import com.enterprise.memory.store.jdbc.JdbcDraftRepository;
import com.enterprise.memory.store.jdbc.JdbcKnowledgeRepository;
import com.enterprise.memory.store.jdbc.PgVectorIndex;
import com.enterprise.memory.store.neo4j.Neo4jGraph;
import org.neo4j.driver.Driver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Конфигурация хранилища. Два режима:
 * <ul>
 *   <li><b>memory</b> (по умолчанию) — in-memory реализации всех портов, без внешних сервисов;</li>
 *   <li><b>postgres</b> — реляционные адаптеры (PostgreSQL + pgvector, Neo4j по желанию).</li>
 * </ul>
 * Векторный индекс и граф переключаются отдельными свойствами
 * {@code memory.store.vector} и {@code memory.store.graph}.
 */
@Configuration
public class StoreConfiguration {

    // ---------- In-memory режим (по умолчанию) ----------

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "memory", matchIfMissing = true)
    public ContentRepository inMemoryContentRepository() {
        return new InMemoryContentRepository();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "memory", matchIfMissing = true)
    public KnowledgeRepository inMemoryKnowledgeRepository() {
        return new InMemoryKnowledgeRepository();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "memory", matchIfMissing = true)
    public DraftRepository inMemoryDraftRepository() {
        return new InMemoryDraftRepository();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "memory", matchIfMissing = true)
    public AuditPort inMemoryAuditLog() {
        return new InMemoryAuditLog();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.vector", havingValue = "memory", matchIfMissing = true)
    public VectorIndexPort inMemoryVectorIndex() {
        return new InMemoryVectorIndex();
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.graph", havingValue = "memory", matchIfMissing = true)
    public GraphPort inMemoryGraph() {
        return new InMemoryGraph();
    }

    // ---------- Реляционный режим (PostgreSQL) ----------

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "postgres")
    public ContentRepository jdbcContentRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcContentRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "postgres")
    public KnowledgeRepository jdbcKnowledgeRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcKnowledgeRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "postgres")
    public DraftRepository jdbcDraftRepository(JdbcTemplate jdbcTemplate) {
        return new JdbcDraftRepository(jdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.mode", havingValue = "postgres")
    public AuditPort jdbcAuditLog(JdbcTemplate jdbcTemplate) {
        return new JdbcAuditLog(jdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.vector", havingValue = "pgvector")
    public VectorIndexPort pgVectorIndex(JdbcTemplate jdbcTemplate) {
        return new PgVectorIndex(jdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(name = "memory.store.graph", havingValue = "neo4j")
    public GraphPort neo4jGraph(Driver driver) {
        return new Neo4jGraph(driver);
    }
}