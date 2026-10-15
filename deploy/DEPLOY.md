# Enterprise Memory — Production Deployment Guide

## Prerequisites on Target VM (192.168.1.69)

- Docker Engine ≥ 24.0
- Docker Compose v2 (`docker compose`)
- ≥ 4 GB RAM (рекомендуется 8+ ГБ вместе с Whisper), 2+ CPU cores
- Ports 8080 (app + веб-интерфейс), 5432 (PostgreSQL), 7474/7687 (Neo4j), 8000 (Whisper) open

## Quick Start (on VM)

```bash
# 1. Copy the project to the VM (from your workstation)
scp -r memory_deploy/ user@192.168.1.69:/opt/

# 2. On the VM, prepare environment
cd /opt/memory_deploy
cp deploy/.env.example .env
# EDIT .env with strong passwords and real API keys!
nano .env

# 3. Deploy
./deploy/up.sh --build

# 4. Verify
./deploy/verify.sh
```

## Environment Variables (`.env`)

| Variable | Default | Description |
|---|---|---|
| `POSTGRES_DB` | `memory` | PostgreSQL database name |
| `POSTGRES_USER` | `memory` | PostgreSQL user |
| `POSTGRES_PASSWORD` | `changeme-postgres` | **Must change** |
| `NEO4J_USERNAME` | `neo4j` | Neo4j user |
| `NEO4J_PASSWORD` | `changeme-neo4j` | **Must change** |
| `MEMORY_GRAPH` | `neo4j` | `neo4j` or `memory` |
| `API_KEY_ADMIN` | `changeme-admin-key` | **Must change** |
| `TENANT_ADMIN` | `prod-tenant` | Admin tenant ID |
| `API_KEY_DEMO` | `changeme-demo-key` | Demo key |
| `TENANT_DEMO` | `demo-tenant` | Demo tenant ID |
| `OPENAI_API_KEY` | *(empty)* | Optional: enable OpenAI profile |
| `MEMORY_AI_PROVIDER` | `deterministic` | AI chat provider: `deterministic` \| `gigachat` \| `openai` \| `ollama` |
| `GIGACHAT_CREDENTIALS` | *(empty)* | GigaChat Authorization key (Base64), нужен при `gigachat` |
| `GIGACHAT_MODEL` | `GigaChat-2` | Модель GigaChat (`GigaChat`, `GigaChat-2`, `GigaChat-Pro`, …) |
| `GIGACHAT_SCOPE` | `GIGACHAT_API_PERS` | OAuth scope GigaChat |
| `JWT_SECRET` | `changeme-…` | **Must change**: секрет подписи JWT (≥ 16 символов) |
| `JWT_TTL_MINUTES` | `720` | Время жизни JWT-токена (мин) |
| `ADMIN_USERNAME` | `admin` | Логин администратора (создаётся один раз) |
| `ADMIN_PASSWORD` | `changeme-admin-password` | **Must change**: пароль администратора |
| `ADMIN_DISPLAY_NAME` | `Администратор` | Отображаемое имя администратора |
| `MEMORY_AI_STT_PROVIDER` | `whisper-http` | Распознавание речи: `whisper-http` \| `fixture` \| `spring-ai` |
| `WHISPER_MODEL` | `Systran/faster-whisper-small` | Модель faster-whisper (`tiny`/`base`/`small`/`medium`/`large-v3`) |
| `WHISPER_COMPUTE_TYPE` | `int8` | Тип вычислений Whisper (CPU: `int8`) |
| `WHISPER_LANGUAGE` | `ru` | Язык распознавания по умолчанию |
| `JAVA_OPTS` | `-Xmx512m` | JVM heap/settings |

> ⚠️ В продакшене обязательно задайте `JWT_SECRET` и `ADMIN_PASSWORD` — значения по умолчанию
> подходят только для локального запуска. Администратор создаётся один раз при первом старте,
> если таблица пользователей пуста.

### Веб-интерфейс и аутентификация

Веб-интерфейс отдаётся тем же контейнером `app` на корне: `http://<host>:8080/`.
Аутентификация — по логину/паролю с выдачей JWT; машинный доступ остаётся по `X-API-Key`.

```bash
# Вход и получение токена
TOKEN=$(curl -s -X POST http://192.168.1.69:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"<ADMIN_PASSWORD>"}' | jq -r .token)

# Запрос от имени пользователя
curl -s -H "Authorization: Bearer $TOKEN" http://192.168.1.69:8080/api/v1/meta
```

Каналы приёма (веб-интерфейс и API):
`POST /api/v1/ingest/text|document|voice|video` (файловые — `multipart/form-data`, поле `file`).

### Экспорт черновиков договоров

Черновик можно скачать в разделе «Договоры» веб-интерфейса (кнопка «Скачать» с выбором формата)
или через API. Источники и цитаты добавляются отдельным приложением в конце документа.

```bash
# format: docx | pdf | md | txt ; тело — object черновика из /api/v1/contract/draft
curl -s -X POST "http://192.168.1.69:8080/api/v1/contract/export?format=docx" \
  -H "Content-Type: application/json" -H "Authorization: Bearer $TOKEN" \
  -d @draft.json -o draft.docx
```

Кириллица в PDF обеспечивается встроенным шрифтом DejaVu Sans (упакован в образ `app`).

### Распознавание речи (Whisper)

Голос и видео обрабатываются локальным контейнером `whisper`
(`fedirz/faster-whisper-server`, OpenAI-совместимый `POST /v1/audio/transcriptions`). Приложение
обращается к нему по `http://whisper:8000`. Первый запуск скачивает модель (кэш в томе
`whispercache`), поэтому первый запрос может быть медленным.

- Видео: `app` извлекает аудиодорожку через `ffmpeg` (установлен в образе), затем отправляет в Whisper.
- Если Whisper недоступен, каналы «голос»/«видео» вернут ошибку распознавания — текст и документы
  продолжат работать.
- Быстрая проверка: `curl -s http://192.168.1.69:8000/health`.

### GigaChat (Sber)

Реальный LLM-провайдер чата (интерпретация знаний и черновики договоров). Эмбеддинги остаются
локальными (детерминированными, 384 измерения) — это соответствует размерности `vector(384)` в БД.

1. Получите **Authorization key** (Base64 `client_id:client_secret`) в личном кабинете GigaChat.
2. В `.env` укажите:
   ```bash
   MEMORY_AI_PROVIDER=gigachat
   GIGACHAT_CREDENTIALS=<authorization-key>
   GIGACHAT_MODEL=GigaChat-2
   ```
3. Пересоберите и поднимите приложение: `docker compose up -d --build app`.

Клиент сам получает `access_token` (OAuth), кэширует его и повторно аутентифицируется при `401`.
TLS проверяется по российскому корневому CA, встроенному в приложение
(`memory-ai/src/main/resources/gigachat/ru-trusted-ca.pem`).

Проверка: `curl` к `/api/v1/pipeline` должен вернуть `contractDraft.model` вида `GigaChat-2:...`
(а не `deterministic-rules-v1`).

## Service Architecture

```
┌─────────────┐     ┌─────────────┐     ┌─────────────┐
│  Browser    │────▶│   App :8080 │────▶│ Whisper:8000│
│ (SPA + JWT) │     │  (REST/WS)  │     │  (STT, CPU) │
└─────────────┘     └──────┬──────┘     └─────────────┘
                           │
          ┌────────────────┼────────────────┐
          ▼                ▼                ▼
    ┌───────────┐    ┌───────────┐    ┌───────────┐
    │PostgreSQL │    │ pgvector  │    │  Neo4j    │
    │   :5432   │    │  (ext)    │    │  :7687    │
    └───────────┘    └───────────┘    └───────────┘
```

- **db**: `pgvector/pgvector:pg16` — relational store + vector index
- **graph**: `neo4j:5-community` — knowledge graph
- **whisper**: `fedirz/faster-whisper-server:latest-cpu` — локальное распознавание речи (OpenAI-совместимый API)
- **app**: multi-stage build (`maven:3.9.16-eclipse-temurin-25` → `eclipse-temurin:25-jre`), non-root user,
  внутри образа установлен `ffmpeg` (извлечение аудио из видео) и упакован веб-интерфейс (SPA)

All services have healthchecks and `restart: unless-stopped`.

## Useful Commands

```bash
# Logs
docker compose logs -f app
docker compose logs -f db

# Shell into containers
docker exec -it memory-db psql -U memory -d memory
docker exec -it memory-neo4j cypher-shell -u neo4j

# Backup PostgreSQL
docker exec memory-db pg_dump -U memory memory > backup.sql

# Backup Neo4j
docker exec memory-neo4j neo4j-admin database dump neo4j --to-path=/data/backup

# Stop / remove
docker compose down
docker compose down -v  # ⚠️ deletes volumes (data loss!)
```

## Upgrading

```bash
cd /opt/memory_deploy
git pull  # if using git, or re-copy from workstation
./deploy/up.sh --build --pull
./deploy/verify.sh
```

## Troubleshooting

| Symptom | Check |
|---|---|
| App health `DOWN` | `docker compose logs app` — usually DB/Neo4j not ready |
| Neo4j connection refused | `docker compose logs graph` — wait for healthcheck, check `NEO4J_PASSWORD` |
| Pipeline 500 | Check app logs; verify `API_KEY_ADMIN` matches `.env` |
| Login 401 | Проверьте `ADMIN_USERNAME`/`ADMIN_PASSWORD`; администратор создаётся только при пустой таблице |
| Токен «invalid» | Совпадает ли `JWT_SECRET` между перезапусками (секрет меняет подпись) |
| Голос/видео: ошибка STT | `docker compose logs whisper`; проверьте `curl :8000/health` и `WHISPER_MODEL` |
| Первое распознавание долгое | Whisper скачивает модель — дождитесь загрузки, кэш в томе `whispercache` |
| Видео: «ffmpeg не смог…» | Проверьте формат файла; ffmpeg уже в образе `app` |
| Out of memory | Increase `JAVA_OPTS=-Xmx2g` in `.env`; Whisper любит память (модель `small`/`tiny` дешевле) |

## Security Notes

- Change all `changeme-*` passwords in `.env` before first deploy
- Bind DB/Neo4j ports to `127.0.0.1` in `docker-compose.yml` if not needed externally
- Use a reverse proxy (nginx/traefik) with TLS in front of port 8080 for production
- Rotate API keys periodically

## CI/CD Integration

GitHub Actions workflow (`.github/workflows/integration-tests.yml`) already:
- Builds the Docker image
- Runs integration tests against real PostgreSQL + pgvector + Neo4j (Testcontainers)
- On success, image can be pushed to GHCR:

```yaml
- name: Push to GHCR
  if: github.ref == 'refs/heads/main'
  run: |
    echo "${{ secrets.GHCR_TOKEN }}" | docker login ghcr.io -u ${{ github.actor }} --password-stdin
    docker tag memory-app:latest ghcr.io/${{ github.repository }}/memory-app:${{ github.sha }}
    docker push ghcr.io/${{ github.repository }}/memory-app:${{ github.sha }}
```

Then on VM: `docker compose pull && docker compose up -d` (no build needed).