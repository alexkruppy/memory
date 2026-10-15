#!/usr/bin/env bash
# Verify Enterprise Memory deployment
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(dirname "$SCRIPT_DIR")"
ENV_FILE="${PROJECT_ROOT}/.env"

# Load production keys/URLs from .env so the smoke test uses the real API key.
if [[ -f "$ENV_FILE" ]]; then
    set -a
    # shellcheck disable=SC1090
    source "$ENV_FILE"
    set +a
fi

API_URL="${API_URL:-http://localhost:8080}"
API_KEY="${API_KEY_ADMIN:-dev-key}"

echo "🔍 Verifying Enterprise Memory deployment..."
echo "   API: $API_URL"
echo "   Key: ${API_KEY:0:4}****"

# 1. Health
echo -n "1. /actuator/health: "
health=$(curl -sf "$API_URL/actuator/health" | jq -r '.status' 2>/dev/null || echo "FAIL")
if [[ "$health" == "UP" ]]; then echo "✓ UP"; else echo "✗ $health"; exit 1; fi

# 2. DB health (via actuator)
echo -n "2. DB health: "
db_health=$(curl -sf "$API_URL/actuator/health" | jq -r '.components.db.status // "n/a (details hidden)"' 2>/dev/null || echo "unknown")
echo "$db_health"

# 3. Neo4j health
echo -n "3. Neo4j health: "
neo4j_health=$(curl -sf "$API_URL/actuator/health" | jq -r '.components.neo4j.status // "n/a (details hidden)"' 2>/dev/null || echo "unknown")
echo "$neo4j_health"

# 4. Pipeline smoke test
echo -n "4. Pipeline smoke test: "
response=$(curl -sf -X POST "$API_URL/api/v1/pipeline" \
    -H "Content-Type: application/json" \
    -H "X-API-Key: $API_KEY" \
    -d '{
      "sourceId": "verify-'$(date +%s)'",
      "title": "Smoke test",
      "text": "Тестовая запись для проверки пайплайна.",
      "persist": true,
      "buildContract": false
    }' 2>/dev/null) || { echo "✗ request failed"; exit 1; }

status=$(echo "$response" | jq -r '.status' 2>/dev/null || echo "FAIL")
contentId=$(echo "$response" | jq -r '.contentId' 2>/dev/null || echo "none")
if [[ "$status" == "COMPLETED" ]]; then
    echo "✓ COMPLETED (contentId=$contentId)"
else
    echo "✗ status=$status"
    echo "$response" | jq .
    exit 1
fi

# 5. Content retrieval
echo -n "5. Content retrieval: "
content=$(curl -sf -H "X-API-Key: $API_KEY" "$API_URL/api/v1/content/$contentId" 2>/dev/null) || { echo "✗ failed"; exit 1; }
title=$(echo "$content" | jq -r '.title' 2>/dev/null || echo "none")
echo "✓ title=$title"

# 6. Knowledge graph check
echo -n "6. Knowledge graph (entities): "
entities=$(curl -sf -H "X-API-Key: $API_KEY" "$API_URL/api/v1/knowledge/entities?limit=5" 2>/dev/null) || { echo "✗ failed"; exit 1; }
count=$(echo "$entities" | jq '. | length' 2>/dev/null || echo "0")
echo "✓ $count entities"

# 7. Web UI (SPA) is served at the root
echo -n "7. Web UI (SPA) at /: "
index_html=$(curl -sf "$API_URL/" 2>/dev/null || echo "") 
if echo "$index_html" | grep -q "/js/app.js"; then
    echo "✓ SPA served"
else
    echo "✗ index.html not found"; exit 1
fi

# 8. Login (JWT) and authenticated request
echo -n "8. Login → JWT → /api/v1/meta: "
admin_user="${ADMIN_USERNAME:-admin}"
admin_pass="${ADMIN_PASSWORD:-admin123}"
login=$(curl -sf -X POST "$API_URL/api/v1/auth/login" \
    -H "Content-Type: application/json" \
    -d "{\"username\":\"$admin_user\",\"password\":\"$admin_pass\"}" 2>/dev/null || echo "")
token=$(echo "$login" | jq -r '.token // empty' 2>/dev/null || echo "")
if [[ -z "$token" ]]; then echo "✗ login failed"; exit 1; fi
meta_tenant=$(curl -sf -H "Authorization: Bearer $token" "$API_URL/api/v1/meta" | jq -r '.tenant // empty' 2>/dev/null || echo "")
if [[ -n "$meta_tenant" ]]; then
    echo "✓ token ok (tenant=$meta_tenant)"
else
    echo "✗ authenticated request failed"; exit 1
fi

# 9. Whisper STT service (informational — voice/video need it)
echo -n "9. Whisper STT (/health): "
whisper_url="${WHISPER_BASE_URL:-http://localhost:8000}"
if curl -sf "$whisper_url/health" >/dev/null 2>&1; then
    echo "✓ UP"
else
    echo "⚠ not reachable (голос/видео недоступны, остальное работает)"
fi

# 10. Contract draft export (DOCX/PDF/Markdown → file)
echo -n "10. Draft export (pdf/docx): "
export_draft='{"title":"Проверка экспорта","contractType":"поставка","parties":["ООО «Тест»"],
 "sections":[{"heading":"Предмет договора","body":"Поставка товара на 150 000 руб.",
   "citations":[{"factId":"f1","sourceId":"src-verify","locator":"стр. 1","quote":"поставка товара"}],
   "factIds":["f1"]}],
 "sources":[{"sourceId":"src-verify","contentId":"c1","type":"TEXT","title":"Smoke test"}],
 "status":"DRAFT","model":"verify","generatedAt":"2026-01-01T00:00:00Z","warnings":[]}'
tmp_pdf=$(mktemp)
pdf_ok=0
docx_ok=0
if curl -sf -X POST "$API_URL/api/v1/contract/export?format=pdf" \
        -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
        -d "$export_draft" -o "$tmp_pdf" 2>/dev/null; then
    [[ "$(head -c 5 "$tmp_pdf")" == "%PDF-" ]] && pdf_ok=1
fi
if curl -sf -X POST "$API_URL/api/v1/contract/export?format=docx" \
        -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
        -d "$export_draft" -o "$tmp_pdf" 2>/dev/null; then
    [[ "$(head -c 2 "$tmp_pdf")" == "PK" ]] && docx_ok=1
fi
rm -f "$tmp_pdf"
if [[ "$pdf_ok" == "1" && "$docx_ok" == "1" ]]; then
    echo "✓ pdf + docx"
else
    echo "✗ pdf=$pdf_ok docx=$docx_ok"
    exit 1
fi

echo ""
echo "✅ All verification checks passed!"