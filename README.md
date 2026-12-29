# Enterprise Memory — корпоративная память

MVP-платформа, которая превращает корпоративный контент (документы, переписку, голос) в
подтверждённые факты памяти и использует их для **подготовки черновиков договоров с цитатами
и ссылками на источники**.

**Стек:** Java 25 · Spring Boot 4.0.8 · Spring AI 2.0.1 · Maven (многомодульный реактор) ·
PostgreSQL + pgvector · Neo4j (адаптер) · Flowable-конвейер · JWT + API-key аутентификация ·
WebSocket · встроенный веб-интерфейс (SPA).

> Платформа полностью работает **офлайн по умолчанию**: детерминированная (правиловая)
> «AI»-интерпретация без внешних вызовов. Реальные LLM/эмбеддинги/STT подключаются профилем
> `openai` (см. [docs/AI_LAYER.md](docs/AI_LAYER.md)).

---

## Модули

| Модуль | Назначение |
|---|---|
| `memory-domain` | Модели, порты, DTO, ошибки, общая логика (11 тестов) |
| `memory-ai` | Детерминированные/LLM-интерпретаторы, JSON Schema-валидация, эмбеддинги, STT (в т.ч. Whisper-HTTP), TTS (Silero-HTTP), промпты (34) |
| `memory-store` | Хранилища: in-memory (по умолчанию), JDBC (PostgreSQL/pgvector), Neo4j (14) |
| `memory-ingestion` | Нормализация текста, документов (Tika: PDF/DOCX/ODT/RTF), аудио (6) |
| `memory-knowledge` | Извлечение сущностей/фактов/связей с валидацией (7) |
| `memory-retrieval` | Гибридный поиск: вектор + ключевые слова + граф, RRF-слияние (4) |
| `memory-contract-agent` | Черновик договора: детерминированные шаблоны или LLM, цитаты, доказательства (4) |
| `memory-orchestrator` | Конвейер шагов: принять → понять → запомнить → проиндексировать → найти → черновик (5) |
| `memory-app` | REST/WebSocket API, веб-интерфейс (SPA), Spring Security (JWT + API-ключи), каналы приёма (текст/документ/голос/видео), Flyway-миграции, аудит (25) |

## Быстрый старт

### Docker / GitHub (рекомендуется для развёртывания)

В репозитории есть весь стек: `Dockerfile`, `docker-compose.yml` (PostgreSQL + pgvector, Neo4j,
Whisper, Silero TTS, приложение и HTTPS-прокси Caddy), `deploy/.env.example`, скрипты
`deploy/up.sh` и `deploy/verify.sh`.

```bash
git clone https://github.com/alexkruppy/memory.git
cd memory

# Создаст .env с безопасными паролями/ключами и поднимет весь стек
./deploy/up.sh --build

# Проверка (нужны curl и jq)
./deploy/verify.sh
```

Либо вручную:

```bash
cp deploy/.env.example .env
nano .env   # смените changeme-*, при необходимости CADDY_SITE_ADDRESS/CADDY_DEFAULT_SNI
./deploy/up.sh --build
```

После запуска:
- HTTP (API и SPA): `http://localhost:8080/`
- HTTPS (Caddy, внутренний CA): `https://<IP-хоста>/` и `https://<IP-хоста>:8443/`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- Логин: `admin` / пароль из `ADMIN_PASSWORD` в `.env`.

`.env` не коммитится в Git и создаётся автоматически при первом запуске `up.sh`.
Подробности, HTTPS-сертификат Caddy и настройки для другого IP/домена — в
[deploy/DEPLOY.md](deploy/DEPLOY.md).

### Локальный запуск из исходников (Windows, без Docker)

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

### Веб-интерфейс

Встроенный SPA доступен на корне приложения (`http://localhost:8080/`) — собирать ничего не нужно:
статитика лежит в `memory-app/src/main/resources/static` и упакована в тот же jar.

- **Вход:** логин/пароль → JWT (`POST /api/v1/auth/login`). Администратор по умолчанию создаётся
  при первом старте, если таблица пользователей пуста (`ADMIN_USERNAME`/`ADMIN_PASSWORD`, по
  умолчанию `admin`/`admin123` — обязательно смените в продакшене).
- **Разделы:** Обзор (статистика + конфигурация), Загрузка (4 канала), Знания (сущности/факты/связи),
  Поиск (гибридный), Договоры (черновики), Настройки.
- **Каналы приёма:** текст, документ (Tika), голос (распознавание речи), видео (извлечение
  аудиодорожки через `ffmpeg` → распознавание речи).
- **Распознавание речи:** локальный контейнер Whisper с OpenAI-совместимым API
  (`MEMORY_AI_STT_PROVIDER=whisper-http`, `WHISPER_BASE_URL`), см. `docker-compose.yml`.
- **Синтез речи:** локальный Silero TTS (русский `v4_ru`, голос `baya`, CPU) в сайдкаре `tts`;
  приложение вызывает `POST /api/v1/tts`, а веб-интерфейс воспроизводит полученный WAV.
- **Температура ответов LLM:** на странице «Ответы» ползунок «Температура LLM» (0–2) задаёт значение для сессии
  (всех вопросов текущего диалога, отдельно для поиска по памяти и свободного стиля) или только для следующего вопроса;
  значение передаётся с текстовым и голосовым запросом. «Новый диалог» сбрасывает температуру сессии к серверному дефолту;
  общий дефолт — `MEMORY_AI_ANSWER_TEMPERATURE` (для `openscale`/`openai` fallback — `OPENAI_TEMPERATURE`), приоритет:
  поле запроса → общая настройка → значение промпта. `GET /api/v1/meta` показывает действующие значения.
- **Онтология и устранение дублей:** детерминированный резолвер сущностей до сохранения сводит опечатки и словоформы
  к каноническому термину встроенной онтологии (`карсь` → `карась`), автоматически объединяет уверенные совпадения и
  складывает спорные пары в очередь проверки. В разделе «Знания» есть вкладки «Дубли» (подтверждение/отклонение,
  сканирование существующей базы) и «Онтология» (классы, термины, типы связей). Внешние классы и термины можно
  подключить JSON-файлом через `memory.ontology.path` / `MEMORY_ONTOLOGY_PATH` (см. `GET /api/v1/ontology`).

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

### Экспорт черновика в файл

Готовый черновик можно скачать в одном из форматов — кнопкой в разделе «Договоры» или через API.
Источники и цитаты выносятся отдельным приложением в конце документа.

```bash
# Выгрузка PDF: тело — ранее полученный object черновика (как из /contract/draft)
curl -s -X POST "http://localhost:8080/api/v1/contract/export?format=pdf" \
  -H "Content-Type: application/json" -H "X-API-Key: dev-key" \
  -d @draft.json -o draft.pdf
```

Форматы: `docx` (Word), `pdf`, `md` (Markdown), `txt` (простой текст). Кириллица в PDF
обеспечивается встроенным шрифтом DejaVu Sans.

## API (префикс `/api/v1`; аутентификация — `X-API-Key` или `Authorization: Bearer <JWT>`)

| Метод | Путь | Назначение |
|---|---|---|
| POST | `/auth/login` | Вход по логину/паролю → JWT (публичный) |
| GET | `/auth/me` | Профиль текущего пользователя |
| POST | `/auth/logout` | Выход (клиентский, токен stateless) |
| POST | `/ingest/text` | Канал «текст»: приём текста и запуск конвейера |
| POST | `/ingest/document` | Канал «документ» (multipart `file`; Tika → конвейер) |
| POST | `/ingest/voice` | Канал «голос» (multipart `file`; STT → конвейер) |
| POST | `/ingest/video` | Канал «видео» (multipart `file`; ffmpeg → STT → конвейер) |
| GET | `/meta` · `/meta/stats` | Конфигурация провайдеров и сводная статистика тенанта |
| GET | `/content?limit=` | Список принятого контента тенанта |
| GET | `/content/{contentId}` | Контент по id |
| POST | `/content` | Приём текста (JSON: `sourceId, title, text, language, metadata`) |
| POST | `/content/file` | Приём файла (multipart: `file, sourceId`, опц. `title, language, metadata`) |
| GET | `/knowledge/entities` · `/knowledge/entities/{id}` · `/…/{id}/facts` | Сущности и их факты |
| GET | `/knowledge/facts?query=&sourceId=&limit=` | Факты (поиск по частичным совпадениям) |
| GET | `/knowledge/facts/{factId}` | Факт по id |
| GET | `/knowledge/relations?entityId=` | Связи |
| GET | `/knowledge/merge-candidates?status=PENDING` | Очередь кандидатов на объединение дублей |
| POST | `/knowledge/merge-candidates/scan` | Идемпотентный поиск дублей в существующей базе |
| POST | `/knowledge/merge-candidates/{id}/approve` · `/reject` | Подтвердить или отклонить кандидата |
| POST | `/knowledge/entities/{sourceId}/merge/{targetId}` | Прямое объединение сущностей |
| GET | `/ontology` | Версия, классы, термины и типы связей онтологии |
| GET | `/search?q=&topK=&types=&entityId=&graphDepth=` | Гибридный поиск |
| POST | `/ask` · `/ask/voice` | Ответы по памяти/свободный стиль (опц. `temperature` 0–2; голос — multipart) |
| GET/DELETE | `/ask/history?mode=memory\|free` | История и очистка контекста выбранного режима |
| POST | `/contract/draft` | Черновик из проиндексированной памяти |
| GET | `/contract/drafts` · `/contract/drafts/{draftId}` | История черновиков |
| POST | `/contract/export?format=docx\|pdf\|md\|txt` | Экспорт черновика в файл (тело — черновик) |
| POST | `/pipeline` | Сквозной конвейер (`contract` + `buildContract=true` → черновик) |
| POST | `/tts` | Синтез речи Silero TTS (`text`, опц. `voice`) → `audio/wav` |
| POST | `/voice/transcribe` | STT (multipart `file`, опц. `transcript`) |
| POST | `/voice/contract` | Голос → черновик (`sourceId, text, contract`) |
| WS | `/ws/voice?api_key=` | Голосовой поток (см. [docs/VOICE.md](docs/VOICE.md)) |

Документация OpenAPI (Swagger UI): `http://localhost:8080/swagger-ui.html`.

## Режимы конфигурации (`memory.*`)

| Свойство | Значения по умолчанию | Профили |
|---|---|---|
| `memory.ontology.path` | пусто (встроенная онтология) | env `MEMORY_ONTOLOGY_PATH` — путь к внешнему JSON |
| `memory.store.mode` | `memory` | `postgres` (`application-docker.yml`) |
| `memory.store.vector` | `memory` | `pgvector` |
| `memory.store.graph` | `memory` | `neo4j` (опционально) |
| `memory.ai.provider` | `deterministic` | `gigachat` · `openai` · `openscale` · `ollama` |
| `memory.ai.answer.temperature` | пусто (промпты: память `0.3`, свободный стиль `0.7`) | env `MEMORY_AI_ANSWER_TEMPERATURE` (fallback `OPENAI_TEMPERATURE` для `openscale`/`openai`) |
| `memory.ai.embedding.provider` | `deterministic` | `spring-ai` |
| `memory.ai.stt.provider` | `fixture` | `spring-ai` · `whisper-http` |
| `memory.ai.tts.provider` | `fixture` | `silero-http` (Docker-профиль) |
| `memory.auth.jwt-secret` | dev-значение | env `JWT_SECRET` (≥ 16 символов) |
| `memory.auth.jwt-ttl-minutes` | `720` | env `JWT_TTL_MINUTES` |
| `memory.ingest.ffmpeg-path` | `ffmpeg` | env `FFMPEG_PATH` |

Локальный запуск с PostgreSQL+pgvector (нужен Docker):

```bash
docker compose up -d --build
# http://localhost:8080 — профиль docker уже выставлен для сервиса app
```

Профиль `openai` (реальные модели): `java -jar memory-app/target/memory-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=openai` при `OPENAI_API_KEY=…` (подробнее в [docs/AI_LAYER.md](docs/AI_LAYER.md)).

Профиль `openscale` (OpenAI-совместимый API, например `https://api.openscale.so/v1` с моделью `deepseek/deepseek-v4.1-flash`): `SPRING_PROFILES_ACTIVE=docker,openscale`, `MEMORY_AI_PROVIDER=openscale`; ключ и параметры задаются через `OPENAI_API_KEY` и `OPENAI_*` в `.env`. Клиент сжимает запросы gzip и читает ответ до закрытия JSON-объекта; в Docker профиль фиксирует IPv4-адрес Cloudflare-края через `OPENSCALE_HOST_IP`. Температура ответов задаётся через `MEMORY_AI_ANSWER_TEMPERATURE` (если не задана — `OPENAI_TEMPERATURE`), а также полем `temperature` запроса или формой «Ответы» (подробнее в [docs/AI_LAYER.md](docs/AI_LAYER.md)).

## Документация

- [deploy/DEPLOY.md](deploy/DEPLOY.md) — развёртывание из GitHub через Docker Compose, HTTPS/Caddy, обновление
- [docs/RUNBOOK.md](docs/RUNBOOK.md) — пошаговый сценарий демо и curl-примеры
- [docs/AI_LAYER.md](docs/AI_LAYER.md) — AI-слой: детерминированный и реальные провайдеры, валидация
- [docs/VOICE.md](docs/VOICE.md) — голосовой WebSocket-канал и связка «голос → договор»
- [docs/SECURITY.md](docs/SECURITY.md) — аутентификация, изоляция тенантов, аудит
- [docs/PROMPTS.md](docs/PROMPTS.md) — промпты и JSON-схемы вывода LLM

## Качество

- 168 юнит/интеграционных тестов, все зелёные офлайн; full-reactor `mvn test` — BUILD SUCCESS.
  В том числе наборы для веб-входа (`JwtServiceTest`, `AuthServiceTest`, `AuthApiIntegrationTest`),
  Whisper-STT (`WhisperHttpSpeechToTextAdapterTest`), Silero-TTS (`SileroHttpTextToSpeechAdapterTest`,
  `TtsApiIntegrationTest`) и температуры ответов LLM (`AnswerTemperatureSettingsTest`, `AskServiceTest`,
  `AskApiIntegrationTest`, `SpringAiLlmClientTest`).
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