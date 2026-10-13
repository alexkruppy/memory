# AI-слой: детерминированный (по умолчанию) и реальные провайдеры

Модуль `memory-ai` реализует порты `LlmPort`, `EmbeddingPort`, `SpeechToTextPort`.
По умолчанию платформа работает **полностью офлайн** и детерминированно — это гарантирует
одинаковые результаты сборок и позволяет прогонять сквозные сценарии в CI без сети и ключей.

## Выбор провайдеров

| Порт | Свойство | Значения | Bean |
|---|---|---|---|
| LLM | `memory.ai.provider` | `deterministic` (default) · `openai` · `ollama` | `DeterministicLlmClient` / `SpringAiLlmClient` |
| Модель LLM | `memory.ai.model` | `gpt-4o-mini` (default) · `llama3.1` (ollama) | — |
| Эмбеддинги | `memory.ai.embedding.provider` | `deterministic` (default) · `spring-ai` | `DeterministicEmbeddingAdapter` / `SpringAiEmbeddingAdapter` |
| Размерность | `memory.ai.embedding.dimensions` | `384` (детерминированные) | — |
| STT | `memory.ai.stt.provider` | `fixture` (default) · `spring-ai` | `FixtureTranscriptionAdapter` / `SpringAiTranscriptionAdapter` |
| Модель STT | `memory.ai.stt.model` | `whisper-1` | — |
| Ретраи | `memory.ai.retry.max-attempts` · `.backoff-ms` · `.multiplier` | `3` · `200` · `2.0` | `RetryExecutor` |
| Таймаут | `memory.ai.timeout-ms` | `60000` | `RetryExecutor` |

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

- Юнит-тесты AI-слоя (22) используют моки и детерминированные реализации. Реальные провайдеры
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