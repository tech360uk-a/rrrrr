#!/usr/bin/env bash
set -euo pipefail

# Idempotent server-side bootstrap for initial owner contact records.
# NEVER hardcode real phone numbers in this script or commit .env.production.
# Reads OWNER_BOOTSTRAP_CONTACTS from a chmod 600 .env.production file and seeds
# PostgreSQL using parameterized psql variables (ON CONFLICT DO NOTHING).
# Usage:
#   ./bootstrap-owner-contacts.sh [--dry-run]

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${SCRIPT_DIR}/.env.production"
SCHEMA_SQL="${SCRIPT_DIR}/sql/001_owner_contacts_bootstrap.sql"
DRY_RUN=false

if [[ "${1:-}" == "--dry-run" ]]; then
  DRY_RUN=true
fi

normalize_bd_phone() {
  local raw="$1"
  local cleaned
  cleaned="$(printf '%s' "${raw}" | tr -d '[:space:]-()')"
  if [[ "${cleaned}" =~ ^01[3-9][0-9]{8}$ ]]; then
    printf '+880%s' "${cleaned:1}"
  elif [[ "${cleaned}" =~ ^8801[3-9][0-9]{8}$ ]]; then
    printf '+%s' "${cleaned}"
  elif [[ "${cleaned}" =~ ^\+[1-9][0-9]{7,14}$ ]]; then
    printf '%s' "${cleaned}"
  else
    return 1
  fi
}

fingerprint_phone() {
  printf '%s' "$1" | sha256sum | awk '{print substr($1,1,12)}'
}

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "ERROR: ${ENV_FILE} not found. Copy .env.production.example to .env.production and chmod 600 it." >&2
  exit 1
fi

PERMS="$(stat -c '%a' "${ENV_FILE}" 2>/dev/null || stat -f '%Lp' "${ENV_FILE}")"
if [[ "${PERMS}" != "600" && "${PERMS}" != "400" ]]; then
  echo "ERROR: ${ENV_FILE} permissions are ${PERMS}. Run: chmod 600 ${ENV_FILE}" >&2
  exit 1
fi

set -a
# shellcheck source=/dev/null
source "${ENV_FILE}"
set +a

if [[ -z "${OWNER_BOOTSTRAP_CONTACTS:-}" ]]; then
  echo "ERROR: OWNER_BOOTSTRAP_CONTACTS is empty in ${ENV_FILE}." >&2
  exit 1
fi

if [[ "${DRY_RUN}" == "false" ]]; then
  [[ -n "${DATABASE_URL:-}" ]] || { echo "ERROR: DATABASE_URL is required unless --dry-run is set." >&2; exit 1; }
  command -v psql >/dev/null 2>&1 || { echo "ERROR: psql client is required." >&2; exit 1; }
  [[ -f "${SCHEMA_SQL}" ]] || { echo "ERROR: Schema file missing: ${SCHEMA_SQL}" >&2; exit 1; }
  psql "${DATABASE_URL}" -v ON_ERROR_STOP=1 -f "${SCHEMA_SQL}" >/dev/null
fi

IFS=',' read -r -a RAW_LIST <<< "${OWNER_BOOTSTRAP_CONTACTS}"
SEEDED_COUNT=0
SKIPPED_COUNT=0
INDEX=0

for raw in "${RAW_LIST[@]}"; do
  INDEX=$((INDEX + 1))
  trimmed="$(printf '%s' "${raw}" | xargs)"
  [[ -z "${trimmed}" ]] && continue

  if ! normalized="$(normalize_bd_phone "${trimmed}")"; then
    echo "ERROR: Contact entry #${INDEX} failed E.164/Bangladesh normalization." >&2
    exit 1
  fi
  fp="$(fingerprint_phone "${normalized}")"
  label="Initial Owner Contact ${INDEX}"

  if [[ "${DRY_RUN}" == "true" ]]; then
    echo "[DRY-RUN] Validated entry #${INDEX} (sha256_prefix=${fp}) -> initial status=PENDING_VERIFICATION, admin_authorized=false, marketing_consent=false"
    continue
  fi

  INSERTED_ID="$(psql "${DATABASE_URL}" -v ON_ERROR_STOP=1 -tA \
    -v phone_e164="${normalized}" \
    -v phone_fp="${fp}" \
    -v contact_label="${label}" <<'SQL'
WITH inserted AS (
    INSERT INTO owner_contacts (
        phone_e164,
        phone_fingerprint,
        label,
        verification_status,
        admin_authorized,
        marketing_consent,
        is_bootstrap
    )
    VALUES (:'phone_e164', :'phone_fp', :'contact_label', 'PENDING_VERIFICATION', FALSE, FALSE, TRUE)
    ON CONFLICT (phone_e164) DO NOTHING
    RETURNING id
),
audit AS (
    INSERT INTO owner_contact_audit_logs (owner_contact_id, phone_fingerprint, action, actor, detail)
    SELECT id, :'phone_fp', 'BOOTSTRAP_SEEDED', 'system-bootstrap',
           'Seeded as PENDING_VERIFICATION; admin_authorized=false; marketing_consent=false'
    FROM inserted
    RETURNING owner_contact_id
)
SELECT COALESCE((SELECT id::text FROM inserted), '');
SQL
)"

  if [[ -n "${INSERTED_ID}" ]]; then
    SEEDED_COUNT=$((SEEDED_COUNT + 1))
    echo "[SEEDED] entry #${INDEX} (sha256_prefix=${fp}, status=PENDING_VERIFICATION)"
  else
    SKIPPED_COUNT=$((SKIPPED_COUNT + 1))
    psql "${DATABASE_URL}" -v ON_ERROR_STOP=1 -q \
      -v phone_fp="${fp}" <<'SQL'
INSERT INTO owner_contact_audit_logs (owner_contact_id, phone_fingerprint, action, actor, detail)
SELECT id, :'phone_fp', 'BOOTSTRAP_SKIPPED_EXISTS', 'system-bootstrap',
       'Existing record preserved untouched (idempotent rerun)'
FROM owner_contacts WHERE phone_fingerprint = :'phone_fp';
SQL
    echo "[SKIPPED] entry #${INDEX} already exists (sha256_prefix=${fp}, preserved untouched)"
  fi
done

OTP_MODE="${OTP_PROVIDER_MODE:-unconfigured_manual_pending}"
echo "Bootstrap finished: seeded=${SEEDED_COUNT}, skipped=${SKIPPED_COUNT}, otp_provider_mode=${OTP_MODE}"
if [[ "${OTP_MODE}" == "unconfigured_manual_pending" ]]; then
  echo "NOTICE: OTP delivery provider is NOT configured. Owner contact verification remains BLOCKED (PENDING_VERIFICATION)."
  echo "See docs/OWNER_VERIFICATION_PROCEDURE.md for secure independent manual verification steps."
fi
