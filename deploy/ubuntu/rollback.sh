#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
LATEST_BACKUP="$(ls -1t "${SCRIPT_DIR}/backups"/alo-gateway-proxy-*.tar.gz 2>/dev/null | head -n 1 || true)"

if [[ -z "${LATEST_BACKUP}" ]]; then
  echo "ERROR: No backup archives found in ${SCRIPT_DIR}/backups" >&2
  exit 1
fi

echo "Rolling back to ${LATEST_BACKUP}..."
bash "${SCRIPT_DIR}/restore.sh" "${LATEST_BACKUP}"
