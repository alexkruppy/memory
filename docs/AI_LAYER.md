# AI-слой: детерминированный (по умолчанию) и реальные провайдеры

Модуль `memory-ai` реализует порты `LlmPort`, `EmbeddingPort`, `SpeechToTextPort`.
По умолчанию платформа работает **полностью офлайн** и детерминированно — это гарантирует
одинаковые результаты сборок и позволяет прогонять сквозные сценарии в CI без сети и ключей.

## Выбор провайдеров

| Порт | Свойство | Значения | Bean |
|---|---|---|---|
| LLM | `memory.ai.provider` | `deterministic` (default) · `openai` · `openscale` · `ollama` | `DeterministicLlmClient` / `SpringAiLlmClient` / `OpenAiCompatibleLlmClient` |
| Модель LLM | `memory.ai.model` | `gpt-4o-mini` (default) · `llama3.1` (ollama) | — |
| Эмбеддинги | `memory.ai.embedding.provider` | `deterministic` (default) · `spring-ai` | `DeterministicEmbeddingAdapter` / `SpringAiEmbeddingAdapter` |
| Размерность | `memory.ai.embedding.dimensions` | `384` (детерминированные) | — |
| STT | `memory.ai.stt.provider` | `fixture` (default) · `spring-ai` | `FixtureTranscriptionAdapter` / `SpringAiTranscriptionAdapter` |
| Модель STT | `memory.ai.stt.model` | `whisper-1` | — |
| Ретраи | `memory.ai.retry.max-attempts` · `.backoff-ms` · `.multiplier` | `3` · `200` · `2.0` | `RetryExecutor` |
| Таймаут | `memory.ai.timeout-ms` | `60000` | `RetryExecutor` |
| Температура ответов LLM | `memory.ai.answer.temperature` (env `MEMORY_AI_ANSWER_TEMPERATURE`) | `0.0`–`2.0`; пусто — промпты (`0.3` память / `0.7` свободный стиль) | `AnswerTemperatureSettings` |

## Температура ответов LLM

Температура применяется к ответам `/api/v1/ask` и `/api/v1/ask/voice` (включая свободный стиль и приветствия),
но не меняет температуры промптов извлечения/договоров.

Приоритет:

1. поле `temperature` конкретного запроса (`/ask` JSON или multipart `/ask/voice`), допустимо `0.0`–`2.0`;
2. `memory.ai.answer.temperature` / env `MEMORY_AI_ANSWER_TEMPERATURE` (`0.0`–`2.0`);
3. значение `temperature` из промпта (`answer-with-citations.md` — `0.3`, `free-style.md` — `0.7`).

- Для профилей `openscale` и `openai` при пустой `MEMORY_AI_ANSWER_TEMPERATURE` используется
  `OPENAI_TEMPERATURE` (для `openscale` по умолчанию `0.1`).
- Значения вне диапазона `0.0`–`2.0` отклоняются с `400 VALIDATION_FAILED`; некорректная
  конфигурация `memory.ai.answer.temperature` приводит к ошибке при старте.
- `OpenAiCompatibleLlmClient`, `GigaChatLlmClient` и `SpringAiLlmClient` получают итоговую
  температуру через `LlmRequest.temperature`.
- На странице «Ответы» ползунок «Температура LLM» (0–2, шаг 0.01) имеет область действия:
  - «Сессия» — значение действует для всех последующих вопросов текущего диалога и сохраняется
    в `localStorage` отдельно для режимов `memory` и `free` (`memory.ask.temperature.session.<mode>`);
    если значение не задано, используется серверный дефолт из `/api/v1/meta`; «Новый диалог» сбрасывает
    температуру сессии к этому дефолту;
  - «Вопрос» — значение применяется только к следующему текстовому или голосовому вопросу,
    после успешного ответа ползунок возвращается к температуре сессии.
- Значение ползунка передаётся как `temperature` с текстовым и голосовым запросом; устаревшее
  общее значение `memory.ask.temperature` автоматически переносится в температуры сессий.
- `GET /api/v1/meta` в `llm.temperature` возвращает `source` (`prompt`/`configured`), действующие
  значения `memory`/`free`, `configured` (если задана) и диапазон `min`/`max`.

## Детерминированный режим

- `DeterministicLlmClient` (`deterministic-rules-v1`): интерпретация контента правилами
  (`RuleBasedExtractor`) — сущности, факты (PARTY, ROLE, OBLIGATION, DEADLINE, TERM, AMOUNT,
  CONDITION, CONTACT, STATUS, LOCATION, MISC), связи. Никаких сетевых вызовов.
- `DeterministicEmbeddingAdapter` (`deterministic-hash-embedding-v1`): хэш-векторы размерности
  384, детерминированные для одинакового текста.
- `FixtureTranscriptionAdapter` (`fixture-transcription`): расшифровка берётся из опции
  `transcript`, из текстового файла или `<имя>.transcript.txt` (опция `transcriptPath`).
  Настоящий звук **не распознаётся** локально — это намеренно.

## Профиль `openai` (реальный AI)

`application-openai.yml` переключает:

- `memory.ai.provider: openai`, модель `OPENAI_MODEL` (default `gpt-4o-mini`);
- `memory.ai.embedding.provider: spring-ai`, модель `OPENAI_EMBEDDING_MODEL`
  (default `text-embedding-3-small`);
- `memory.ai.stt.provider: spring-ai`, модель Whisper (`whisper-1`);
- включает авто-конфигурации Spring AI: `spring.ai.model.chat/embedding/audio.transcription: openai`
  и `spring.ai.chat/embedding/audio.transcription.enabled: true`.

Запуск:

```bash
export OPENAI_API_KEY=sk-...
java -jar memory-app/target/memory-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=openai
```

При комбинировании с Docker: `--spring.profiles.active=docker,openai`.

**Почему в базовом `application.yml` стоит `spring.ai.model.*: none` и dummy-ключ:** авто-конфигурации
Spring AI active по умолчанию (`matchIfMissing=true`) и падают на старте без ключа. Базовые
настройки их выключают; профиль `openai` снова включает и подставляет реальные ключи.

## Профиль `openscale` (OpenAI-совместимый API)

Профиль `docker,openscale` включает нативный `OpenAiCompatibleLlmClient` для
`https://api.openscale.so/v1` (модель по умолчанию `deepseek/deepseek-v4.1-flash`, `reasoning_effort=none`).
Детерминированные эмбеддинги и `whisper-http` STT при этом не меняются.

Переменные окружения / `.env`:

```bash
SPRING_PROFILES_ACTIVE=docker,openscale
MEMORY_AI_PROVIDER=openscale
OPENAI_API_KEY=...                    # ключ OpenScale, только в .env, не коммитить
OPENAI_BASE_URL=https://api.openscale.so/v1
OPENAI_MODEL=deepseek/deepseek-v4.1-flash
OPENAI_REASONING_EFFORT=none
OPENAI_TEMPERATURE=0.1               # fallback ответов и температура клиента OpenScale
# MEMORY_AI_ANSWER_TEMPERATURE=0.5   # явная температура ответов (приоритетнее OPENAI_TEMPERATURE)
OPENAI_MAX_TOKENS=8192
OPENAI_GZIP_REQUEST=true              # включено по умолчанию
# OPENSCALE_HOST_IP=104.21.58.189      # IPv4 Cloudflare-края для docker-compose extra_hosts
```

Особенности обхода зависаний OpenScale/Cloudflare:

- JSON-запрос сжимается gzip (`Content-Encoding: gzip`): без сжатия тела около 4 КБ и больше
  могут зависать до таймаута.
- Ответ читается через `BodyHandlers.ofInputStream()` инкрементально; чтение завершается, как только
  получен полный JSON-объект. Это защищает от отсутствующего финального нулевого chunk
  (`Transfer-Encoding: chunked`) со стороны Cloudflare.
- В `docker-compose.yml` для `api.openscale.so` задан `extra_hosts` с IPv4-адресом
  `104.21.58.189` (переопределяется `OPENSCALE_HOST_IP`), чтобы контейнер не выбирал
  недоступный/зависающий edge или IPv6.
- Таймаут одной попытки — `memory.ai.openscale.request-timeout-ms` (15 с), число попыток —
  `memory.ai.openscale.max-attempts` (3). При зависании/сетевой ошибке запрос повторяется;
  это позволяет пережить периодические «залипания» OpenScale/Cloudflare без 60-секундного
  ожидания и без немедленного перехода на экстрактивный fallback.

## Ollama

```bash
docker run -d -p 11434:11434 ollama/ollama
curl -X POST http://localhost:11434/api/generate -d '{"model":"llama3.1","prompt":"hi"}'
java -jar memory-app-0.1.0-SNAPSHOT.jar \
  --spring.profiles.active=openai \
  --memory.ai.provider=ollama --memory.ai.model=llama3.1 \
  --spring.ai.ollama.chat.enabled=true
```

## Валидация вывода LLM (до записи в память)

1. **JSON Schema**: `JsonSchemaValidator` сверяет ответ модели со схемами
   `schemas/extraction.schema.json` и `schemas/contract-sections.schema.json`
   (community-validator, строгие типы и обязательные поля).
2. **Строгий парсер**: `AiOutputParser` запрещает неизвестные поля (`ignoreUnknown=false`).
   Нарушение → `ValidationFailedException` (REST: `400 VALIDATION_FAILED`).
3. **Повторные попытки**: `RetryExecutor` оборачивает вызовы (retryable → `AiInvocationException`).
4. **Проверки знаний**: `KnowledgeValidator` — обязательные сущности, консистентность
   факт/субъект, ограничения значений.

## Промпты

`memory-ai/src/main/resources/prompts/*.md` (`knowledge-extraction`, `content-summary`,
`contract-sections`). Инструкции по проектированию и сами промпты — в [docs/PROMPTS.md](docs/PROMPTS.md).

## Тесты

- Юнит-тесты AI-слоя (43) используют моки и детерминированные реализации. Реальные провайдеры
  (OpenAI/Ollama/Whisper) в автотестах **не вызываются**: это требует ключей и сети и делало бы
  сборку невоспроизводимой. Проверка реального AI — вручную по [docs/RUNBOOK.md](RUNBOOK.md).
- Интеграционные тесты хранилища (PostgreSQL + pgvector через Testcontainers) лежат в
  `memory-app` (`PostgresPipelineIntegrationTest`) и помечены тегом `integration`. Тег по умолчанию
  исключён (`surefire.excludedGroups`), без Docker класс авто-пропускается
  (`@Testcontainers(disabledWithoutDocker = true)`). Запуск при наличии Docker:

```bash
& .tools\apache-maven-3.9.16\bin\mvn.cmd -B -pl memory-app test -Dgroups=integration -Dsurefire.excludedGroups=
```

В CI эти тесты гоняются на GitHub-раннере — `.github/workflows/integration-tests.yml`.