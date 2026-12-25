#!/usr/bin/env bash
# Backup the ALO Gateway platform stack (PostgreSQL dump + config archive).
# Writes atomic archives with .sha256 sidecars into ${PLATFORM_DIR}/backups/.
# Database dump requires the platform postgres container to be running;
# set SKIP_DB=true to back up configuration only.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PLATFORM_DIR="${PLATFORM_DIR:-${SCRIPT_DIR}/../../platform}"
COMPOSE_FILE="${PLATFORM_DIR}/docker-compose.yml"
ENV_FILE="${PLATFORM_DIR}/.env"
BACKUP_DIR="${PLATFORM_DIR}/backups"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
KEEP="${KEEP_BACKUPS:-14}"

command -v docker >/dev/null 2>&1 || { echo "ERROR: docker is required." >&2; exit 1; }
[[ -f "${COMPOSE_FILE}" ]] || { echo "ERROR: ${COMPOSE_FILE} not found." >&2; exit 1; }
mkdir -p -m 700 "${BACKUP_DIR}"
umask 077

# --- 1) PostgreSQL dump (custom-format compressed SQL via pg_dump) ---
if [[ "${SKIP_DB:-false}" != "true" ]]; then
  if docker compose -f "${COMPOSE_FILE}" ps --status running postgres 2>/dev/null | grep -q postgres; then
    # shellcheck disable=SC1090
    set -a; source "${ENV_FILE}"; set +a
    DUMP="${BACKUP_DIR}/db-${TIMESTAMP}.sql.gz"
    TMP="${DUMP}.tmp.$$"
    docker compose -f "${COMPOSE_FILE}" exec -T postgres \
      pg_dump -U "${POSTGRES_USER:-alo_gateway}" -d "${POSTGRES_DB:-alo_gateway}" --clean --if-exists \
      | gzip -9 > "${TMP}"
    # Integrity: gzip stream must decode fully and be non-empty.
    test -s "${TMP}" && gzip -t "${TMP}"
    mv "${TMP}" "${DUMP}"
    ( cd "${BACKUP_DIR}" && sha256sum "$(basename "${DUMP}")" > "$(basename "${DUMP}").sha256" )
    echo "DB backup written: ${DUMP} (+ .sha256 sidecar)"
  else
    echo "WARNING: platform postgres container is not running; skipping DB dump." >&2
  fi
fi

# --- 2) Configuration archive (.env included; directory is 0700, files 0600) ---
CONFIG_ARCHIVE="${BACKUP_DIR}/config-${TIMESTAMP}.tar.gz"
TMP_CFG="${CONFIG_ARCHIVE}.tmp.$$"
config_files=()
for f in docker-compose.yml .env nginx/templates/default.conf.template; do
  if [[ -f "${PLATFORM_DIR}/${f}" ]]; then
    config_files+=("${f}")
  else
    echo "WARNING: skipping missing ${f}" >&2
  fi
done
[[ ${#config_files[@]} -gt 0 ]] || { echo "ERROR: no configuration files found." >&2; exit 1; }
tar -czf "${TMP_CFG}" -C "${PLATFORM_DIR}" "${config_files[@]}"
mv "${TMP_CFG}" "${CONFIG_ARCHIVE}"
( cd "${BACKUP_DIR}" && sha256sum "$(basename "${CONFIG_ARCHIVE}")" > "$(basename "${CONFIG_ARCHIVE}").sha256" )
echo "Config backup written: ${CONFIG_ARCHIVE} (+ .sha256 sidecar)"

# --- 3) Retention: keep newest KEEP_BACKUPS db dumps and config archives ---
for pattern in 'db-*.sql.gz' 'config-*.tar.gz'; do
  # shellcheck disable=SC2086
  ls -1t "${BACKUP_DIR}"/${pattern} 2>/dev/null | tail -n +$((KEEP + 1)) | while IFS= read -r old; do
    rm -f "${old}" "${old}.sha256"
    echo "Pruned old backup: ${old}"
  done
done
echo "backup-platform.sh: done."
