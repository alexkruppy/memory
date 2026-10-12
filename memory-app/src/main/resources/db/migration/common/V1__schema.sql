-- Общая схема: совместима с H2 (локальный профиль) и PostgreSQL (docker-профиль).
-- Колонки и ограничения повторяют SQL из memory-store/jdbc адаптеров.

CREATE TABLE memory_content (
    content_id  VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id   VARCHAR(64)   NOT NULL,
    source_id   VARCHAR(128)  NOT NULL,
    source_type VARCHAR(16)   NOT NULL,
    title       VARCHAR(300),
    text        VARCHAR(1000000),
    language    VARCHAR(8),
    metadata    VARCHAR(200000),
    segments    VARCHAR(200000),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_content_tenant_created ON memory_content (tenant_id, created_at);
CREATE INDEX idx_memory_content_tenant_source ON memory_content (tenant_id, source_id);

CREATE TABLE memory_entity (
    entity_id      VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id      VARCHAR(64)   NOT NULL,
    name           VARCHAR(300)  NOT NULL,
    canonical_name VARCHAR(300)  NOT NULL,
    kind           VARCHAR(32)   NOT NULL,
    aliases        VARCHAR(200000),
    attributes     VARCHAR(200000),
    confidence     DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    source_id      VARCHAR(128),
    evidence       VARCHAR(200000),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_entity_tenant_created ON memory_entity (tenant_id, created_at);
CREATE INDEX idx_memory_entity_tenant_canonical ON memory_entity (tenant_id, canonical_name);

CREATE TABLE memory_fact (
    fact_id          VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id        VARCHAR(64)   NOT NULL,
    subject_id       VARCHAR(64)   NOT NULL,
    subject_name     VARCHAR(300)  NOT NULL,
    predicate        VARCHAR(300)  NOT NULL,
    kind             VARCHAR(32)   NOT NULL,
    object_text      VARCHAR(1000),
    object_entity_id VARCHAR(64),
    fact_value       VARCHAR(300),
    valid_from       TIMESTAMP WITH TIME ZONE,
    valid_to         TIMESTAMP WITH TIME ZONE,
    confidence       DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    source_id        VARCHAR(128),
    evidence         VARCHAR(200000),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_fact_tenant_created ON memory_fact (tenant_id, created_at);
CREATE INDEX idx_memory_fact_subject ON memory_fact (subject_id);
CREATE INDEX idx_memory_fact_tenant_source ON memory_fact (tenant_id, source_id);

CREATE TABLE memory_relation (
    relation_id      VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id        VARCHAR(64)   NOT NULL,
    from_entity_id   VARCHAR(64)   NOT NULL,
    from_entity_name VARCHAR(300)  NOT NULL,
    to_entity_id     VARCHAR(64)   NOT NULL,
    to_entity_name   VARCHAR(300)  NOT NULL,
    kind             VARCHAR(32)   NOT NULL,
    confidence       DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    evidence         VARCHAR(200000),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_relation_tenant_created ON memory_relation (tenant_id, created_at);

CREATE TABLE memory_draft (
    draft_id   VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id  VARCHAR(64)   NOT NULL,
    title      VARCHAR(300),
    payload    VARCHAR(2000000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_draft_tenant_created ON memory_draft (tenant_id, created_at);

CREATE TABLE memory_audit_event (
    event_id      VARCHAR(64)  NOT NULL PRIMARY KEY,
    tenant_id     VARCHAR(64)  NOT NULL,
    actor         VARCHAR(128),
    action        VARCHAR(64)  NOT NULL,
    resource_type VARCHAR(64),
    resource_id   VARCHAR(128),
    outcome       VARCHAR(16)  NOT NULL,
    details       VARCHAR(200000),
    occurred_at   TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_audit_tenant_occurred ON memory_audit_event (tenant_id, occurred_at);