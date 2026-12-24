-- Сохраняемые контексты диалогов на странице «Ответы».
-- У каждого режима (free — свободный стиль, memory — поиск по памяти)
-- своя независимая лента в рамках тенанта и пользователя.

CREATE TABLE memory_ask_message (
    message_id VARCHAR(64)   NOT NULL PRIMARY KEY,
    tenant_id  VARCHAR(64)   NOT NULL,
    actor      VARCHAR(128)  NOT NULL,
    mode       VARCHAR(16)   NOT NULL,
    role       VARCHAR(16)   NOT NULL,
    content    VARCHAR(4000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_memory_ask_message_scope
    ON memory_ask_message (tenant_id, actor, mode, created_at);
