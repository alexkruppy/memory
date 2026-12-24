# Безопасность: API-ключи, изоляция тенантов, аудит

## Модель аутентификации

Платформа использует **статический API-ключ** (`X-API-Key`) как основу аутентификации.
Каждый ключ привязан к тенанту и «актору»:

```yaml
memory:
  security:
    api-keys:
      - key: dev-key          # отдаётся клиенту
        tenant: t1            # изоляция данных
        actor: api-dev        # субъект для аудита
      - key: demo-key
        tenant: demo
        actor: api-demo
```

Реализация: `security/ApiKeyFilter` (OncePerRequestFilter) + `SecurityConfiguration`
(Spring Security, stateless).

## Поток запроса

```
X-API-Key: dev-key
   │
   ▼
ApiKeyFilter
   ├─ не публичный путь и нет ключа      → 401 {"code":"UNAUTHORIZED",...}
   ├─ ключ неизвестен                    → 401
   └─ ключ принят:
        TenantContext.set(tenant=t1, actor=api-dev)
        SecurityContext: UsernamePasswordAuthenticationToken(ROLE_API)
        chain.doFilter(...)
        finally: TenantContext.clear()
```

- Ключ принимается из заголовка `X-API-Key` или query-параметра `api_key`
  (для WebSocket-хендшейка).
- Публичны только `/actuator/health`, `/actuator/info`, `/v3/api-docs/**`, `/swagger-ui/**`.
  `ApiKeyFilter.shouldNotFilter` пропускает те же пути — они не требуют ключа.
- Весь остальной API — `anyRequest().authenticated()`.

## Изоляция тенантов

**Тенант не приходит от клиента ни в одном запросе.** Контроллеры читают
`TenantContext.tenantId()` и прокидывают его во все порты:

- in-memory хранилища (`InMemory*Repository`) хранят объекты по тенанту;
- JDBC-адаптеры (`Jdbc*Repository`) фильтруют по `tenant_id`;
- векторный индекс (`PgVectorIndex`) — по `(tenant_id, item_id)`;
- WebSocket-сессия фиксирует тенант на хендшейке (`TenantHandshakeInterceptor`) —
  подменить его в сообщениях нельзя.

## Аудит

`AuditService` (обёртка над `AuditPort`) пишет событие в `memory_audit_event` на каждый
ключевой вызов: `CONTENT_INGEST`, `VOICE_TRANSCRIBE`, `VOICE_CONTRACT`, `CONTRACT_DRAFT`,
`PIPELINE_RUN`. Поля: `tenant_id`, `actor`, `action`, `resource_type`, `resource_id`,
`outcome`, `details` (JSON), `occurred_at`.

## Что не входит в MVP (и как усилить)

- **Хэширование ключей**: сейчас ключи хранятся открытым текстом в конфиге. Для продакшена —
  хранилище секретов (Vault/SSM) и хэши (SHA-256) с сравнением по константному времени.
- **Rate limiting**: добавить Gateway-фильтр (Bucket4j) на ключ/тенант.
- **Rot-ация ключей**: заводить несколько валидных ключей с `expiresAt` и логикой ротации.
- **HTTPS**: за reverse-proxy (TLS-termination).
- **RBAC**: сейчас все ключи получают `ROLE_API`; расширить до ролей и матрицы прав
  по ресурсам (`acl` на уровне `resource_type`).
- **Аудит PII**: маскирование полей, экспорт в SIEM.

## Включение реального AI не ослабляет безопасность

Профиль `openai` только добавляет провайдеров (`spring.ai.*`); API-ключ OpenAI хранится через
переменную окружения (`OPENAI_API_KEY`) и не попадает в ответы API платформы.