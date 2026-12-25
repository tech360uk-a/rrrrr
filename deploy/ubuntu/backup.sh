#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKUP_DIR="${SCRIPT_DIR}/backups"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
ARCHIVE="${BACKUP_DIR}/alo-gateway-proxy-${TIMESTAMP}.tar.gz"

install -d -m 700 "${BACKUP_DIR}"
umask 077

# Include only files that exist (nginx.rendered.conf may not exist before the first
# deploy); required config files are reported when skipped so a partial backup
# is visible in logs instead of silently failing tar.
files=()
for f in docker-compose.yml nginx.conf nginx.rendered.conf .env.production; do
  if [[ -f "${SCRIPT_DIR}/${f}" ]]; then
    files+=("${f}")
  else
    echo "backup.sh: WARNING skipping missing ${f}" >&2
  fi
done
if [[ ${#files[@]} -eq 0 ]]; then
  echo "ERROR: no configuration files found to back up in ${SCRIPT_DIR}" >&2
  exit 1
fi

# Write to a temp name first so an interrupted backup never leaves a partial
# archive that rollback.sh could mistake for a valid one.
tmp_archive="${ARCHIVE}.tmp.$$"
tar -czf "${tmp_archive}" -C "${SCRIPT_DIR}" "${files[@]}"
mv "${tmp_archive}" "${ARCHIVE}"

# Integrity sidecar: restore.sh/rollback.sh verify this before trusting the archive.
( cd "${BACKUP_DIR}" && sha256sum "$(basename "${ARCHIVE}")" > "$(basename "${ARCHIVE}").sha256" )

echo "Backup written: ${ARCHIVE} (+ .sha256 sidecar)"
