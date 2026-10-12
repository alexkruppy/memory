# Промпты и JSON-схемы вывода LLM

Все промпты — в `memory-ai/src/main/resources/prompts/`, схемы — в
`memory-ai/src/main/resources/schemas/`. Формат: Markdown + YAML-frontmatter,
загрузка через `PromptLibrary`.

| Промпт | Схема | Назначение |
|---|---|---|
| `knowledge-extraction.md` | `extraction.schema.json` | Сущности, факты, связи из нормализованного текста + доказательства |
| `content-summary.md` | — | Краткое содержание контента |
| `contract-sections.md` | `contract-sections.schema.json` | Разделы черновика строго из подтверждённых фактов памяти |

## Значение для надёжности

Пара «промпт → схема → валидация» — ключевой контур достоверности платформы:

1. Промпт запрещает выдумывать данные и требует дословные цитаты (`quote`).
2. Ответ **валидируется по JSON Schema до записи в память** (`JsonSchemaValidator`):
   типы, обязательные поля, допустимые `kind`-значения.
3. `AiOutputParser` отклоняет ответы с неизвестными полями (`ignoreUnknown=false`) —
   модель не может «протащить» несанкционированные поля.
4. `KnowledgeValidator` проверяет целостность: ссылки сущностей существуют, значения корректны.
5. При сбое — `RetryExecutor` повторяет с экспоненциальной задержкой; в финале —
   `ValidationFailedException` или `AiInvocationException` (REST-слой отдаёт машиночитаемую ошибку).

Каждый факт записывается вместе с `evidence[].quote` = дословной подстрокой исходника и
`sourceId`. Именно поэтому черновик договора способен процитировать источник — никакой
«модельной» информации без подтверждения в память не попадает.

## Детерминированный режим — те же контракты

`RuleBasedExtractor` (без LLM) выдаёт **тот же JSON-контракт**, что ожидают схемы:
те же `kind`, те же поля `subject/predicate/object/value/quote`. Это позволяет прогонять
конвейер и тесты полностью офлайн, а при переключении на OpenAI — получать то же
модельное представление.

## Правила правки промптов

- **Не убирайте** требование «отвечай только JSON» и «quote — дословная подстрока».
- Любое изменение вывода: сначала правьте схему, затем промпт, затем мокайте валидацию
  в `memory-ai` тестах.
- Увеличивая `maxTokens`, сверяйтесь с реальным размером сегментов (`memory-ingestion`),
  чтобы не упереться в лимиты.
- `temperature` для extraction — 0.0 (извлечение), для contract-sections — 0.2
  (допустима небольшая вариативность формулировок).

## Трассируемость «цитата → источник»

Построение цепочки от черновика до исходника:

```
contractDraft.sections[i].citations[j].factId
   └─ memory_fact.fact_id (kind, object, value)
        └─ memory_fact.evidence[0].quote  = дословная подстрока исходного текста
        └─ memory_fact.source_id / contentId
             └─ memory_content.text (можно выгрузить по GET /api/v1/content/{contentId})
```

Запрос факта по id:

```bash
curl -s -H "X-API-Key: dev-key" http://localhost:8080/api/v1/knowledge/facts/{factId}
```