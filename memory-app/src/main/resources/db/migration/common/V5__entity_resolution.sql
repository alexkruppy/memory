-- Разрешение сущностей: алиасы (варианты написания/опечатки) и очередь кандидатов на объединение.

CREATE TABLE memory_entity_alias (
    alias_id         VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id        VARCHAR(64)   NOT NULL,
    entity_id        VARCHAR(64)   NOT NULL,
    alias            VARCHAR(300)  NOT NULL,
    normalized_alias VARCHAR(300)  NOT NULL,
    source_id        VARCHAR(128),
    confidence       DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_entity_alias_lookup ON memory_entity_alias (tenant_id, normalized_alias);
CREATE INDEX idx_memory_entity_alias_entity ON memory_entity_alias (tenant_id, entity_id);

CREATE TABLE memory_entity_merge_candidate (
    candidate_id     VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id        VARCHAR(64)   NOT NULL,
    source_entity_id VARCHAR(64)   NOT NULL,
    source_name      VARCHAR(300)  NOT NULL,
    source_kind      VARCHAR(32)   NOT NULL,
    target_entity_id VARCHAR(64)   NOT NULL,
    target_name      VARCHAR(300)  NOT NULL,
    target_kind      VARCHAR(32)   NOT NULL,
    score            DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    reason           VARCHAR(1000),
    status           VARCHAR(16)   NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    resolved_at      TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_memory_entity_merge_candidate_status
    ON memory_entity_merge_candidate (tenant_id, status, created_at);
