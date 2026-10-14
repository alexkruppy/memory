# Enterprise Memory — Production Deployment Guide

## Prerequisites on Target VM (192.168.1.69)

- Docker Engine ≥ 24.0
- Docker Compose v2 (`docker compose`)
- ≥ 4 GB RAM, 2 CPU cores recommended
- Ports 8080 (app), 5432 (PostgreSQL), 7474/7687 (Neo4j) open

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
| `JAVA_OPTS` | `-Xmx512m` | JVM heap/settings |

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
┌─────────────┐     ┌─────────────┐
│   Client    │────▶│   App :8080 │
└─────────────┘     └──────┬──────┘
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
- **app**: multi-stage build (`maven:3.9.16-eclipse-temurin-25` → `eclipse-temurin:25-jre`), non-root user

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
| Out of memory | Increase `JAVA_OPTS=-Xmx2g` in `.env` |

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