# Enterprise Memory — корпоративная память

MVP-платформа, которая превращает корпоративный контент (документы, переписку, голос) в
подтверждённые факты памяти и использует их для **подготовки черновиков договоров с цитатами
и ссылками на источники**.

**Стек:** Java 25 · Spring Boot 4.0.8 · Spring AI 2.0.1 · Maven (многомодульный реактор) ·
PostgreSQL + pgvector · Neo4j (адаптер) · Flowable-конвейер · API-key аутентификация · WebSocket.

> Платформа полностью работает **офлайн по умолчанию**: детерминированная (правиловая)
> «AI»-интерпретация без внешних вызовов. Реальные LLM/эмбеддинги/STT подключаются профилем
> `openai` (см. [docs/AI_LAYER.md](docs/AI_LAYER.md)).

---

## Модули

| Модуль | Назначение |
|---|---|
| `memory-domain` | Модели, порты, DTO, ошибки, общая логика (22 теста) |
| `memory-ai` | Детерминированные/LLM-интерпретаторы, JSON Schema-валидация, эмбеддинги, STT, промпты (22) |
| `memory-store` | Хранилища: in-memory (по умолчанию), JDBC (PostgreSQL/pgvector), Neo4j (13) |
| `memory-ingestion` | Нормализация текста, документов (Tika: PDF/DOCX/ODT/RTF), аудио (6) |
| `memory-knowledge` | Извлечение сущностей/фактов/связей с валидацией (7) |
| `memory-retrieval` | Гибридный поиск: вектор + ключевые слова + граф, RRF-слияние (4) |
| `memory-contract-agent` | Черновик договора: детерминированные шаблоны или LLM, цитаты, доказательства (4) |
| `memory-orchestrator` | Конвейер шагов: принять → понять → запомнить → проиндексировать → найти → черновик (5) |
| `memory-app` | REST/WebSocket API, Spring Security (API-ключи), Flyway-миграции, аудит (11) |

## Быстрый старт

```bash
cd C:\Users\Administrator\Desktop\Projects\Memory

# Полная сборка + тесты (офлайн, in-memory хранилища)
& .tools\apache-maven-3.9.16\bin\mvn.cmd -B install

# Локальный запуск (порт 8080, H2 + Flyway, детерминированный AI)
& .tools\apache-maven-3.9.16\bin\mvn.cmd -pl memory-app spring-boot:run
```

Проверка:

```bash
curl -s http://localhost:8080/actuator/health        # {"status":"UP"}
curl -s -H "X-API-Key: dev-key" http://localhost:8080/api/v1/content   # []
```

API-ключи по умолчанию (`application.yml` → `memory.security.api-keys`):
`dev-key` (тенант `t1`), `demo-key` (тенант `demo`).

### Сквозной сценарий одной командой

```bash
curl -s -X POST http://localhost:8080/api/v1/pipeline \
  -H "Content-Type: application/json" -H "X-API-Key: dev-key" \
  -d '{
    "sourceId":"src-45","title":"Договор поставки",
    "text":"Договор № 45-2024 между ООО «Ромашка» и ООО «Вектор». ООО «Ромашка», в лице генерального директора Иванова Ивана Петровича, обязуется оплатить 150 000 рублей не позднее 30.06.2024. Иванов Иван Петрович действует на основании Устава. Срок оказания услуг — 30 календарных дней с даты подписания.",
    "persist":true,"buildContract":true,
    "contract":{"title":"Договор поставки № 45","contractType":"поставка",
                "counterparty":"ООО «Вектор»","instructions":"Подготовить проект к подписанию","topK":10}
  }'
```

В ответе `status: "COMPLETED"`, `contentId`, шаги конвейера и `contractDraft` — черновик с
секциями, цитатами (`sections[].citations[].quote`) и ссылками на источник (`sources[]`).

## API (префикс `/api/v1`, обязательный заголовок `X-API-Key`)

| Метод | Путь | Назначение |
|---|---|---|
| GET | `/content?limit=` | Список принятого контента тенанта |
| GET | `/content/{contentId}` | Контент по id |
| POST | `/content` | Приём текста (JSON: `sourceId, title, text, language, metadata`) |
| POST | `/content/file` | Приём файла (multipart: `file, sourceId`, опц. `title, language, metadata`) |
| GET | `/knowledge/entities` · `/knowledge/entities/{id}` · `/…/{id}/facts` | Сущности и их факты |
| GET | `/knowledge/facts?query=&sourceId=&limit=` | Факты (поиск по частичным совпадениям) |
| GET | `/knowledge/facts/{factId}` | Факт по id |
| GET | `/knowledge/relations?entityId=` | Связи |
| GET | `/search?q=&topK=&types=&entityId=&graphDepth=` | Гибридный поиск |
| POST | `/contract/draft` | Черновик из проиндексированной памяти |
| GET | `/contract/drafts` · `/contract/drafts/{draftId}` | История черновиков |
| POST | `/pipeline` | Сквозной конвейер (`contract` + `buildContract=true` → черновик) |
| POST | `/voice/transcribe` | STT (multipart `file`, опц. `transcript`) |
| POST | `/voice/contract` | Голос → черновик (`sourceId, text, contract`) |
| WS | `/ws/voice?api_key=` | Голосовой поток (см. [docs/VOICE.md](docs/VOICE.md)) |

Документация OpenAPI (Swagger UI): `http://localhost:8080/swagger-ui.html`.

## Режимы конфигурации (`memory.*`)

| Свойство | Значения по умолчанию | Профили |
|---|---|---|
| `memory.store.mode` | `memory` | `postgres` (`application-docker.yml`) |
| `memory.store.vector` | `memory` | `pgvector` |
| `memory.store.graph` | `memory` | `neo4j` (опционально) |
| `memory.ai.provider` | `deterministic` | `openai` · `ollama` |
| `memory.ai.embedding.provider` | `deterministic` | `spring-ai` |
| `memory.ai.stt.provider` | `fixture` | `spring-ai` |

Локальный запуск с PostgreSQL+pgvector (нужен Docker):

```bash
docker compose up -d --build
# http://localhost:8080 — профиль docker уже выставлен для сервиса app
```

Профиль `openai` (реальные модели): `java -jar memory-app/target/memory-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=openai` при `OPENAI_API_KEY=…` (подробнее в [docs/AI_LAYER.md](docs/AI_LAYER.md)).

## Документация

- [docs/RUNBOOK.md](docs/RUNBOOK.md) — пошаговый сценарий демо и curl-примеры
- [docs/AI_LAYER.md](docs/AI_LAYER.md) — AI-слой: детерминированный и реальные провайдеры, валидация
- [docs/VOICE.md](docs/VOICE.md) — голосовой WebSocket-канал и связка «голос → договор»
- [docs/SECURITY.md](docs/SECURITY.md) — аутентификация, изоляция тенантов, аудит
- [docs/PROMPTS.md](docs/PROMPTS.md) — промпты и JSON-схемы вывода LLM

## Качество

- 94 юнит-теста, все зелёные офлайн; full-reactor `mvn install` — BUILD SUCCESS.
- Интеграционные тесты на реальном PostgreSQL + pgvector
  (`memory-app/src/test/java/.../PostgresPipelineIntegrationTest`) используют Testcontainers
  (образ `pgvector/pgvector:pg16`) и помечены тегом `integration`. Тег по умолчанию исключён
  (`surefire.excludedGroups=integration`), а без Docker класс ещё и авто-пропускается
  (`@Testcontainers(disabledWithoutDocker = true)`) — поэтому локальная сборка остаётся зелёной;
  при наличии Docker добавляется ещё 2 теста. Локальный запуск:
  `& .tools\apache-maven-3.9.16\bin\mvn.cmd -B -pl memory-app test -Dgroups=integration -Dsurefire.excludedGroups=`.
- В CI те же тесты выполняются на GitHub-раннере (Docker есть из коробки) — workflow
  [`.github/workflows/integration-tests.yml`](.github/workflows/integration-tests.yml).
  Neo4j-адаптер автотестами пока не покрыт.
- LLM-ответы валидируются по JSON Schema **до** записи в память; каждая цитата прослеживается
  до источника (`sourceId` + `locator` + `quote` + `contentId`).