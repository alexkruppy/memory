-- Пользователи фронтенд-приложения (логин/пароль). Совместимо с H2 и PostgreSQL.
-- Пароли хранятся в виде BCrypt-хеша; тенант привязывает пользователя к его данным.

CREATE TABLE memory_user (
    user_id       VARCHAR(64)  NOT NULL PRIMARY KEY,
    username      VARCHAR(128) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    tenant_id     VARCHAR(64)  NOT NULL,
    display_name  VARCHAR(200),
    role          VARCHAR(32)  NOT NULL,
    enabled       BOOLEAN      NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX idx_memory_user_username ON memory_user (username);
