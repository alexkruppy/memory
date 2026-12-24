-- pgvector-индекс, только для PostgreSQL (docker-профиль).
-- Размерность вектора 384 соответствует детерминированным эмбеддингам по умолчанию.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE memory_vector (
    tenant_id  VARCHAR(64)   NOT NULL,
    item_id    VARCHAR(64)   NOT NULL,
    item_type  VARCHAR(16)   NOT NULL,
    text       VARCHAR(10000),
    metadata   VARCHAR(200000),
    content_id VARCHAR(64),
    embedding  vector(384)   NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, item_id)
);

CREATE INDEX idx_memory_vector_tenant ON memory_vector (tenant_id);
CREATE INDEX idx_memory_vector_item_type ON memory_vector (item_type);