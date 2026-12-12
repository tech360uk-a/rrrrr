#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${SCRIPT_DIR}/.env.production"

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "ERROR: ${ENV_FILE} is missing." >&2
  exit 1
fi

echo "1/3 Creating pre-update backup..."
bash "${SCRIPT_DIR}/backup.sh"

echo "2/3 Pulling updated container images..."
docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${ENV_FILE}" pull
docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${ENV_FILE}" up -d --remove-orphans

echo "3/3 Verifying post-update health..."
bash "${SCRIPT_DIR}/health-check.sh"
