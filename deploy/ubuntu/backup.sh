#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKUP_DIR="${SCRIPT_DIR}/backups"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
ARCHIVE="${BACKUP_DIR}/alo-gateway-proxy-${TIMESTAMP}.tar.gz"

mkdir -p "${BACKUP_DIR}"
tar -czf "${ARCHIVE}" -C "${SCRIPT_DIR}" \
  docker-compose.yml \
  nginx.conf \
  $( [[ -f "${SCRIPT_DIR}/.env.production" ]] && echo ".env.production" )

echo "Backup written: ${ARCHIVE}"
