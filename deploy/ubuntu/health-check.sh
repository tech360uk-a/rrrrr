#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${SCRIPT_DIR}/.env.production"

if [[ -f "${ENV_FILE}" ]]; then
  set -a
  # shellcheck source=/dev/null
  source "${ENV_FILE}"
  set +a
fi

echo "Checking nginx-relay health..."
docker compose -f "${SCRIPT_DIR}/docker-compose.yml" ps
docker exec alo-gateway-nginx-relay wget -qO- http://127.0.0.1:8088/nginx-health

if [[ -n "${ALO_GATEWAY_UPSTREAM_IP:-}" && -n "${ALO_GATEWAY_UPSTREAM_PORT:-}" ]]; then
  echo "Checking upstream Android gateway node (${ALO_GATEWAY_UPSTREAM_IP}:${ALO_GATEWAY_UPSTREAM_PORT})..."
  [[ -n "${ALO_GATEWAY_HEALTH_API_KEY:-}" ]] || { echo "ERROR: Health key required" >&2; exit 1; }
  # Query through the configured secure tunnel; do not echo credentials or responses.
  curl -fsS --max-time 5 -H "x-api-key: ${ALO_GATEWAY_HEALTH_API_KEY}" \
    "http://${ALO_GATEWAY_HEALTH_HOST:-${ALO_GATEWAY_UPSTREAM_IP}}:${ALO_GATEWAY_UPSTREAM_PORT}/health" >/dev/null || {
    echo "WARNING: Android node HTTP bridge unreachable from host." >&2
    exit 1
  }
fi

echo "Health verification complete."
