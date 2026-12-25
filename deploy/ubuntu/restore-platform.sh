#!/usr/bin/env bash
# Restore-test (or, explicitly, restore) an ALO Gateway platform DB dump.
#
# Default mode is ISOLATED: the dump is loaded into a throwaway database
# (alo_gateway_restore_test) inside the same postgres container, row counts of
# key tables are printed, and the test database is dropped. Production data is
# never touched in this mode.
#
# Production restore requires BOTH:
#   CONFIRM_RESTORE=restore-production   (exact string)
#   FORCE_DB_RESTORE=true
# and first writes a fresh safety dump of the current production DB.
#
# Usage: restore-platform.sh <db-YYYYMMDDTHHMMSSZ.sql.gz> [--keep-test-db]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PLATFORM_DIR="${PLATFORM_DIR:-${SCRIPT_DIR}/../../platform}"
COMPOSE_FILE="${PLATFORM_DIR}/docker-compose.yml"
ENV_FILE="${PLATFORM_DIR}/.env"
DUMP="${1:-}"
KEEP_TEST_DB=false
[[ "${2:-}" == "--keep-test-db" ]] && KEEP_TEST_DB=true

[[ -n "${DUMP}" && -f "${DUMP}" ]] || { echo "Usage: $0 <db-dump.sql.gz> [--keep-test-db]" >&2; exit 1; }
command -v docker >/dev/null 2>&1 || { echo "ERROR: docker is required." >&2; exit 1; }

# --- Integrity checks before anything touches a database ---
gzip -t "${DUMP}" || { echo "ERROR: gzip integrity check failed; refusing to restore corrupt dump." >&2; exit 1; }
SIDECAR="${DUMP}.sha256"
if [[ -f "${SIDECAR}" ]]; then
  ( cd "$(dirname "${DUMP}")" && sha256sum -c "$(basename "${SIDECAR}")" >/dev/null ) || {
    echo "ERROR: checksum verification failed; refusing to restore." >&2; exit 1;
  }
  echo "Checksum verified: ${DUMP}"
else
  echo "WARNING: no .sha256 sidecar found for ${DUMP}; proceeding on gzip integrity only." >&2
fi

# Parse only the needed values instead of sourcing the env file as shell.
pg_user="$(grep -E '^POSTGRES_USER=' "${ENV_FILE}" 2>/dev/null | tail -n 1 | cut -d= -f2- || true)"
pg_db="$(grep -E '^POSTGRES_DB=' "${ENV_FILE}" 2>/dev/null | tail -n 1 | cut -d= -f2- || true)"
PG_USER="${pg_user:-alo_gateway}"
PG_DB="${pg_db:-alo_gateway}"
psql_in() {
  docker compose -f "${COMPOSE_FILE}" exec -T postgres psql -U "${PG_USER}" -v ON_ERROR_STOP=1 "$@"
}

count_tables() {
  local target_db="$1"
  psql_in -d "${target_db}" -Atc "
    SELECT 'Organization='||(SELECT count(*) FROM \"Organization\")
        ||' Device='||(SELECT count(*) FROM \"Device\")
        ||' Message='||(SELECT count(*) FROM \"Message\")
        ||' User='||(SELECT count(*) FROM \"User\");"
}

load_dump() {
  local target_db="$1"
  gunzip -c "${DUMP}" | docker compose -f "${COMPOSE_FILE}" exec -T postgres \
    psql -U "${PG_USER}" -d "${target_db}" -v ON_ERROR_STOP=1 -q
}

if [[ "${CONFIRM_RESTORE:-}" == "restore-production" && "${FORCE_DB_RESTORE:-false}" == "true" ]]; then
  echo "PRODUCTION RESTORE requested for database ${PG_DB}."
  SAFETY_DIR="${PLATFORM_DIR}/backups"
  install -d -m 700 "${SAFETY_DIR}"
  SAFETY="${SAFETY_DIR}/db-pre-restore-$(date -u +%Y%m%dT%H%M%SZ).sql.gz"
  docker compose -f "${COMPOSE_FILE}" exec -T postgres \
    pg_dump -U "${PG_USER}" -d "${PG_DB}" --clean --if-exists | gzip -9 > "${SAFETY}.tmp.$$"
  gzip -t "${SAFETY}.tmp.$$" && mv "${SAFETY}.tmp.$$" "${SAFETY}"
  ( cd "${SAFETY_DIR}" && sha256sum "$(basename "${SAFETY}")" > "$(basename "${SAFETY}").sha256" )
  echo "Safety dump of current production DB written: ${SAFETY}"
  load_dump "${PG_DB}"
  echo "Production restore complete. Row counts:"
  count_tables "${PG_DB}"
  exit 0
fi

# --- Isolated restore test (default) ---
TEST_DB="alo_gateway_restore_test"
echo "Isolated restore test into ${TEST_DB} (production database untouched)…"
db_exists="$(psql_in -Atc "SELECT 1 FROM pg_database WHERE datname='${TEST_DB}';")"
if grep -q 1 <<<"${db_exists}"; then
  psql_in -Atc "DROP DATABASE ${TEST_DB};"
fi
psql_in -Atc "CREATE DATABASE ${TEST_DB};"
if ! load_dump "${TEST_DB}"; then
  echo "ERROR: dump failed to load into the isolated test database." >&2
  exit 1
fi
echo "Restored row counts:"
count_tables "${TEST_DB}"
if [[ "${KEEP_TEST_DB}" == "true" ]]; then
  echo "Keeping test database ${TEST_DB} (--keep-test-db)."
else
  psql_in -Atc "DROP DATABASE ${TEST_DB};"
  echo "Test database dropped."
fi
echo "Isolated restore test PASSED for ${DUMP}."
