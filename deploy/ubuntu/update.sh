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

echo "2/3 Re-rendering and validating Nginx, pulling updated images..."
bash "${SCRIPT_DIR}/deploy.sh" || {
  echo "ERROR: Update failed; restoring the pre-update configuration" >&2
  bash "${SCRIPT_DIR}/rollback.sh"
  exit 1
}

echo "3/3 Update complete."
