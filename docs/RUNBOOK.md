# RUNBOOK — как запустить и продемонстрировать платформу

Системные требования: **Java 25**, Maven уже включён в репозиторий (`.tools/apache-maven-3.9.16`),
для Docker-профиля — Docker Desktop.

---

## 1. Сборка (офлайн, детерминированный режим)

```powershell
cd C:\Users\Administrator\Desktop\Projects\Memory
& .tools\apache-maven-3.9.16\bin\mvn.cmd -B install
```

Ожидаемый результат: `BUILD SUCCESS`, 10 модулей, ~94 теста зелёные.

## 2. Локальный запуск (H2 + Flyway, in-memory хранилища)

```powershell
& .tools\apache-maven-3.9.16\bin\mvn.cmd -pl memory-app spring-boot:run
```

или из jar:

```powershell
java -jar memory-app\target\memory-app-0.1.0-SNAPSHOT.jar
```

Проверка:

```bash
curl -s http://localhost:8080/actuator/health
curl -s http://localhost:8080/swagger-ui.html
```

## 3. Демо-сценарий (детерминированный, без сети)

Все запросы ниже используют `X-API-Key: dev-key` (тенант `t1`).

### 3.1 Приём текста

```bash
curl -s -X POST http://localhost:8080/api/v1/content \
  -H "Content-Type: application/json" -H "X-API-Key: dev-key" \
  -d '{"sourceId":"src-45","title":"Договор поставки",
       "text":"Договор № 45-2024 между ООО «Ромашка» и ООО «Вектор». ООО «Ромашка» обязуется оплатить 150 000 рублей не позднее 30.06.2024."}'
# → 201, contentId (UUID)
```

### 3.2 Приём PDF/DOCX (Apache Tika)

```bash
curl -s -X POST http://localhost:8080/api/v1/content/file \
  -H "X-API-Key: dev-key" \
  -F "file=@contract.pdf" -F "sourceId=src-90" -F "title=Договор из PDF"
```

Поддерживаются PDF, DOCX, ODT, RTF, TXT; содержимое извлекается, исходные байты остаются в
`NormalizedContent` (SourceType `DOCUMENT`).

### 3.3 Сквозной конвейер с черновиком договора

```bash
curl -s -X POST http://localhost:8080/api/v1/pipeline \
  -H "Content-Type: application/json" -H "X-API-Key: dev-key" \
  -d '{
    "sourceId":"src-45","title":"Договор поставки",
    "text":"Договор № 45-2024 между ООО «Ромашка» и ООО «Вектор». ООО «Ромашка» обязуется оплатить 150 000 рублей не позднее 30.06.2024.",
    "persist":true,"buildContract":true,
    "contract":{"title":"Договор поставки № 45","contractType":"поставка",
                "counterparty":"ООО «Вектор»","topK":10}
  }'
```

Ключевые поля ответа:

- `status: "COMPLETED"`; `steps[]` — INGEST → INTERPRET → PERSIST → INDEX → RETRIEVE → DRAFT;
- `extractionSummary` — 9 сущностей / 5+ фактов / 4 связи, `violations: 0`;
- `contractDraft.sections[]` — «Стороны договора», «Предмет договора», **«Цена и порядок расчётов»**
  (содержит `150 000 рублей`), «Сроки и порядок исполнения»;
- `contractDraft.sources[]` и `sections[].citations[]` — `sourceId`, `contentId`, `quote` —
  **каждый тезис прослеживается до источника**.

### 3.4 Память знаний

```bash
curl -s -H "X-API-Key: dev-key" "http://localhost:8080/api/v1/knowledge/entities"
curl -s -H "X-API-Key: dev-key" "http://localhost:8080/api/v1/knowledge/facts?limit=50"
curl -s -H "X-API-Key: dev-key" "http://localhost:8080/api/v1/knowledge/facts?query=оплатить 150"
curl -s -H "X-API-Key: dev-key" "http://localhost:8080/api/v1/knowledge/relations"
```

Поиск фактов — частичное совпадение токенов с ранжированием по числу попаданий
(`InMemoryKnowledgeRepository.searchFacts`, первые 8 токенов запроса).

### 3.5 Гибридный поиск

```bash
curl -s -G -H "X-API-Key: dev-key" http://localhost:8080/api/v1/search \
  --data-urlencode "q=поставка ООО «Вектор» 150 000" -d "topK=10" -d "types=FACT,CONTENT"
```

Ответ: `items` (контент, сущности, факты со скорами), `diagnostics` (text/vector rrf).

### 3.6 Черновик из уже проиндексированной памяти

```bash
curl -s -X POST http://localhost:8080/api/v1/contract/draft \
  -H "Content-Type: application/json" -H "X-API-Key: dev-key" \
  -d '{"title":"Договор поставки № 45","contractType":"поставка",
       "counterparty":"ООО «Вектор»","topK":10}'

curl -s -H "X-API-Key: dev-key" http://localhost:8080/api/v1/contract/drafts
```

### 3.7 Голос

- Распознавание (fixture): передайте опцию `transcript` либо загрузите `.txt`:

```bash
curl -s -X POST http://localhost:8080/api/v1/voice/transcribe \
  -H "X-API-Key: dev-key" -F "file=@voice.txt" -F "sourceId=voice-1"
```

- «Голос → черновик» — см. [docs/VOICE.md](docs/VOICE.md).

## 4. PostgreSQL + pgvector (Docker)

```bash
docker compose up -d --build
```

- Приложение стартует с профилем `docker`: `memory.store.mode=postgres`,
  `memory.store.vector=pgvector`; Flyway применяет `V1__schema.sql` (общая) и
  `V2__pg_vector.sql` (`CREATE EXTENSION vector`, таблица `memory_vector`).
- Vector-колонка — `vector(384)` (размерность детерминированных эмбеддингов).
  Для OpenAI-эмбеддингов (1536) измените размерность в `V2__pg_vector.sql`.
- Neo4j-граф — адаптер готов (`memory-store`), для включения добавьте
  `spring-boot-starter-data-neo4j` в `memory-app` и установите `memory.store.graph=neo4j`.
- Тот же сценарий «конвейер → БД» проверяется автотестом `PostgresPipelineIntegrationTest`
  (Testcontainers, образ `pgvector/pgvector:pg16`):
  `& .tools\apache-maven-3.9.16\bin\mvn.cmd -B -pl memory-app test -Dgroups=integration -Dsurefire.excludedGroups=`.

## 5. Реальный AI (OpenAI)

```bash
$env:OPENAI_API_KEY="sk-..."
java -jar memory-app\target\memory-app-0.1.0-SNAPSHOT.jar --spring.profiles.active=openai
```

Подробности и ограничения — в [docs/AI_LAYER.md](docs/AI_LAYER.md).

## 6. Проверка изоляции тенантов

```bash
curl -s -H "X-API-Key: dev-key" http://localhost:8080/api/v1/knowledge/facts    # тенант t1
curl -s -H "X-API-Key: demo-key" http://localhost:8080/api/v1/knowledge/facts   # тенант demo — пусто
curl -s http://localhost:8080/api/v1/content                                    # 401 без ключа
curl -s -H "X-API-Key: wrong" http://localhost:8080/api/v1/content              # 401
```

Аудит всех вызовов — в таблице `memory_audit_event` (H2/Postgres).

## 7. Известные ограничения MVP

- `POST /api/v1/content` только **принимает** контент; извлечение знаний запускает
  `POST /api/v1/pipeline` (или `buildContract=true`). Это намеренно: индексация — отдельный шаг.
- Интеграционные тесты (`PostgresPipelineIntegrationTest`) требуют Docker: без него они
  авто-пропускаются (`disabledWithoutDocker`), а тег `integration` по умолчанию исключён
  (`surefire.excludedGroups`) — сборка остаётся зелёной. В CI они гоняются на GitHub-раннере
  (`.github/workflows/integration-tests.yml`). Neo4j-хранилище автотестами пока не покрыто.
- В Docker-профиле AI остаётся детерминированным, пока не подключён профиль `openai`.