#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ARCHIVE="${1:-}"

if [[ -z "${ARCHIVE}" || ! -f "${ARCHIVE}" ]]; then
  echo "Usage: $0 <path-to-backup.tar.gz>" >&2
  exit 1
fi

tar -xzf "${ARCHIVE}" -C "${SCRIPT_DIR}"
docker run --rm --add-host host.docker.internal:host-gateway \
  -v "${SCRIPT_DIR}/nginx.rendered.conf:/etc/nginx/conf.d/default.conf:ro" nginx:1.27-alpine nginx -t
docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${SCRIPT_DIR}/.env.production" up -d --force-recreate
bash "${SCRIPT_DIR}/health-check.sh"
