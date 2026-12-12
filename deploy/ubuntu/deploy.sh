#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${SCRIPT_DIR}/.env.production"

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "ERROR: ${ENV_FILE} not found. Copy .env.production.example and configure domains/upstreams." >&2
  exit 1
fi

set -a
# shellcheck source=/dev/null
source "${ENV_FILE}"
set +a

command -v docker >/dev/null 2>&1 || { echo "ERROR: docker is required." >&2; exit 1; }
command -v envsubst >/dev/null 2>&1 || { echo "ERROR: gettext-base (envsubst) is required." >&2; exit 1; }

RENDERED_CONF="${SCRIPT_DIR}/nginx.rendered.conf"
envsubst '${ALO_GATEWAY_UPSTREAM_IP} ${ALO_GATEWAY_UPSTREAM_PORT}' < "${SCRIPT_DIR}/nginx.conf" > "${RENDERED_CONF}"
mv "${RENDERED_CONF}" "${SCRIPT_DIR}/nginx.conf"

docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${ENV_FILE}" pull
docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${ENV_FILE}" up -d --remove-orphans

echo "Deployment launched. Running health verification..."
bash "${SCRIPT_DIR}/health-check.sh"
