#!/usr/bin/env bash
# Deploy Enterprise Memory to a Docker host
# Usage: ./up.sh [--build] [--pull] [--no-healthcheck]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"
ENV_FILE="${PROJECT_ROOT}/.env"

cd "$PROJECT_ROOT"

if ! command -v docker >/dev/null 2>&1; then
    echo "❌ docker not found. Install Docker Engine and Docker Compose v2."
    exit 1
fi
if ! docker compose version >/dev/null 2>&1; then
    echo "❌ docker compose v2 not found (required: docker compose)."
    exit 1
fi

generate_hex() {
    local bytes="$1"
    if command -v openssl >/dev/null 2>&1; then
        openssl rand -hex "$bytes"
    else
        head -c "$bytes" /dev/urandom | od -An -tx1 | tr -d ' \n'
    fi
}

set_env_value() {
    local key="$1" value="$2"
    if grep -q "^${key}=" "$ENV_FILE"; then
        sed -i "s|^${key}=.*|${key}=${value}|" "$ENV_FILE"
    else
        printf '\n%s=%s\n' "$key" "$value" >> "$ENV_FILE"
    fi
}

if [[ ! -f "$ENV_FILE" ]]; then
    echo "⚠️  .env not found — creating from deploy/.env.example with generated secrets..."
    cp "$SCRIPT_DIR/.env.example" "$ENV_FILE"
    chmod 600 "$ENV_FILE" 2>/dev/null || true

    set_env_value POSTGRES_PASSWORD "$(generate_hex 16)"
    set_env_value NEO4J_PASSWORD "$(generate_hex 16)"
    set_env_value API_KEY_ADMIN "$(generate_hex 16)"
    set_env_value API_KEY_DEMO "$(generate_hex 16)"
    set_env_value JWT_SECRET "$(generate_hex 32)"
    set_env_value ADMIN_PASSWORD "$(generate_hex 12)"

    # Для Caddy: по умолчанию берём первый IPv4 хоста, чтобы HTTPS работал
    # сразу после клонирования на другой машине. При необходимости поправьте .env.
    HOST_IP="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
    if [[ "$HOST_IP" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]]; then
        set_env_value CADDY_DEFAULT_SNI "$HOST_IP"
        set_env_value CADDY_SITE_ADDRESS "https://${HOST_IP}"
    fi
    echo "   Пароли и ключи сгенерированы и сохранены в .env (файл не коммитится)."
    echo "   Логин администратора: ${ADMIN_USERNAME:-admin}; пароль — в .env (ADMIN_PASSWORD)."
fi

if grep -qE '^[A-Za-z0-9_]+=changeme-' "$ENV_FILE"; then
    echo "⚠️  В .env остались значения changeme-* — смените их перед публичным продакшеном."
fi

# Load .env
set -a
source "$ENV_FILE"
set +a

BUILD_FLAG=""
PULL_FLAG=""
HEALTHCHECK_FLAG=""

for arg in "$@"; do
    case $arg in
        --build) BUILD_FLAG="--build" ;;
        --pull)  PULL_FLAG="--pull" ;;
        --no-healthcheck) HEALTHCHECK_FLAG="--no-healthcheck" ;;
        *) echo "Unknown option: $arg"; exit 1 ;;
    esac
done

echo "🚀 Deploying Enterprise Memory..."
echo "   Profiles: ${SPRING_PROFILES_ACTIVE:-docker}"
echo "   Graph: ${MEMORY_GRAPH:-neo4j}"
echo "   Build: ${BUILD_FLAG:-no}  Pull: ${PULL_FLAG:-no}"

# Pull base images first (optional, speeds up build)
if [[ -n "$PULL_FLAG" ]]; then
    echo "📥 Pulling base images..."
    docker compose pull db graph whisper
fi

# Build and start (force rebuild by removing old image and builder cache)
echo "🧹 Cleaning up old image and builder cache..."
docker rmi memory-app:latest 2>/dev/null || true
docker builder prune -f 2>/dev/null || true

echo "🔨 Building fresh image..."
docker compose build --no-cache $PULL_FLAG
docker compose up -d $BUILD_FLAG

# Wait for health if not disabled
if [[ -z "$HEALTHCHECK_FLAG" ]]; then
    echo "⏳ Waiting for services to become healthy..."
    for svc in db graph app whisper tts; do
        echo -n "   $svc: "
        for i in {1..60}; do
            status=$(docker inspect --format='{{.State.Health.Status}}' "memory-${svc}" 2>/dev/null || echo "none")
            if [[ "$status" == "healthy" ]]; then
                echo "healthy ✓"
                break
            fi
            sleep 2
        done
        if [[ "$status" != "healthy" ]]; then
            echo "timeout ⚠️"
            docker compose logs "$svc" --tail 20
        fi
    done
fi

echo ""
echo "📋 Service status:"
docker compose ps

echo ""
echo "🔗 Endpoints:"
SITE_ADDRESS="${CADDY_SITE_ADDRESS:-https://192.168.1.70}"
echo "   Web UI:    http://localhost:8080/"
echo "   Web UI HTTPS: ${SITE_ADDRESS%/}/ (Caddy; также порт 8443)"
echo "   API:       http://localhost:8080"
echo "   Health:    http://localhost:8080/actuator/health"
echo "   Swagger:   http://localhost:8080/swagger-ui.html"
echo "   Whisper:   http://localhost:8000 (STT)"
echo "   Silero TTS: http://tts:8000 (внутренний сервис, API: POST /api/v1/tts)"
echo "   Neo4j UI:  http://localhost:7474 (neo4j / \$NEO4J_PASSWORD)"
