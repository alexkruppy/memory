# Голос: REST + WebSocket, связка «голос → договор»

Голосовой сценарий живёт в `memory-app`: `VoiceController` (REST), `VoiceService`
(транскрипция + конвейер), `VoiceWebSocketHandler` (поток `/ws/voice`).

## Как это устроено

```
Аудио/текст голоса
   │
   ├─ POST /api/v1/voice/transcribe  (multipart file [+ transcript])
   │        └─ IngestionService.ingestBytes → SpeechToTextPort (fixture | spring-ai → Whisper)
   │        └─ результат сохраняется в память контента, аудируется
   │
   ├─ POST /api/v1/voice/contract  (JSON: sourceId, text, contract)
   │        └─ VoiceService.toContract → PipelineOrchestrator (INGEST→INTERPRET→PERSIST→INDEX→RETRIEVE→DRAFT)
   │
   └─ WS  /ws/voice?api_key=...  (потоковые действия)
            └─ ping | transcribe | contract | бинарные аудио-кадры
```

Провайдер STT:

- **`fixture` (default)** — расшифровка из `transcript`-опции / текстового файла / файла
  `<имя>.transcript.txt`. Полностью офлайн.
- **`spring-ai` (профиль openai)** — Whisper, настоящий поток аудио.

## REST

### Распознавание

```bash
curl -s -X POST http://localhost:8080/api/v1/voice/transcribe \
  -H "X-API-Key: dev-key" \
  -F "file=@meeting.txt" -F "sourceId=voice-1" -F "language=ru"
# {"text":"...","model":"fixture-transcription","contentId":"<uuid>"}
```

### Голос → черновик (сквозной конвейер)

```bash
curl -s -X POST http://localhost:8080/api/v1/voice/contract \
  -H "Content-Type: application/json" -H "X-API-Key: dev-key" \
  -d '{
    "sourceId":"voice-2",
    "text":"Договор между ООО «Ромашка» и ООО «Вектор». «Ромашка» оплатит 150 000 рублей до 30.06.2024.",
    "contract":{"title":"Договор поставки № 45","contractType":"поставка",
                "counterparty":"ООО «Вектор»","topK":10}
  }'
# → PipelineResult: status COMPLETED, contractDraft.sections[] с цитатами
```

## WebSocket `/ws/voice`

### Подключение

WebSocket-хендшейк проходит через Spring Security, поэтому ключ обязателен. Браузерный
`WebSocket` не умеет слать заголовки — используйте query-параметр:

```
ws://localhost:8080/ws/voice?api_key=dev-key
```

Тенант/актор фиксируются на этапе хендшейка (`TenantHandshakeInterceptor`) и не могут быть
подменены клиентом в течение сессии.

### Текстовые сообщения (JSON)

| Сообщение | Ответ |
|---|---|
| `{"action":"ping"}` | `{"type":"pong"}` |
| `{"action":"transcribe","text":"..."}` | `{"type":"transcription","text":"...","model":"...","contentId":"...","sttProvider":"..."}` |
| `{"action":"contract","text":"...","request":{...ContractDraftRequest}}` | `{"type":"pipeline","jobId":"...","status":"COMPLETED","contentId":"...","draft":{...},"errors":[],"steps":[...]}` |

### Бинарные сообщения (аудио)

- В **fixture-режиме** байты декодируются как UTF-8: если это текст — он рассматривается как
  расшифровка; иначе возвращается подсказка использовать текстовый протокол или профиль openai.
- В **openai-режиме** каждый бинарный кадр передаётся в `TranscriptionModel` (Whisper), а текст
  уходит в том же конверте `{"type":"transcription",...}`.

### Пример клиента (Node.js, потоковая транскрипция)

```js
const ws = new WebSocket("ws://localhost:8080/ws/voice?api_key=dev-key");
ws.onopen = () => {
  ws.send(JSON.stringify({action:"transcribe", text:"ООО «Ромашка» обязуется оплатить 150 000 рублей"}));
  ws.send(JSON.stringify({action:"contract", text:"...расшифрованный текст...",
    request:{title:"Договор поставки № 45", contractType:"поставка", counterparty:"ООО «Вектор»"}}));
};
ws.onmessage = (e) => { const m = JSON.parse(e.data); console.log(m.type, m); };
```

## Аудирование голосовых операций

`AuditService` пишет `VOICE_TRANSCRIBE` / `VOICE_CONTRACT` в `memory_audit_event`
(тенант, актор из API-ключа, outcome, jobId).

## Ограничения MVP

- Fixture-провайдер не выполняет настоящий ASR: для живого голоса нужен профиль openai.
- Сессии WebSocket не масштабируются между нодами (in-memory) — для прод. кластера нужен
  распределённый брокер (Redis/Stomp).