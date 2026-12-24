#!/usr/bin/env bash
# Deploy Enterprise Memory to a Docker host
# Usage: ./up.sh [--build] [--pull] [--no-healthcheck]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"
ENV_FILE="${PROJECT_ROOT}/.env"

cd "$PROJECT_ROOT"

if [[ ! -f "$ENV_FILE" ]]; then
    echo "⚠️  .env not found. Copy deploy/.env.example to .env and edit."
    echo "    cp deploy/.env.example .env"
    exit 1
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
        --pull)  PULL_FLAG="--pull always" ;;
        --no-healthcheck) HEALTHCHECK_FLAG="--no-healthcheck" ;;
        *) echo "Unknown option: $arg"; exit 1 ;;
    esac
done

echo "🚀 Deploying Enterprise Memory..."
echo "   Profiles: docker"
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
echo "   Web UI:    http://localhost:8080/"
echo "   API:       http://localhost:8080"
echo "   Health:    http://localhost:8080/actuator/health"
echo "   Swagger:   http://localhost:8080/swagger-ui.html"
echo "   Whisper:   http://localhost:8000 (STT)"
echo "   Silero TTS: http://tts:8000 (внутренний сервис, API: POST /api/v1/tts)"
echo "   Neo4j UI:  http://localhost:7474 (neo4j / \$NEO4J_PASSWORD)"