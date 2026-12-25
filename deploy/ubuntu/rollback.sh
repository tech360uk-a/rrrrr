#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKUP_DIR="${SCRIPT_DIR}/backups"

if [[ ! -d "${BACKUP_DIR}" ]]; then
  echo "ERROR: no backups directory at ${BACKUP_DIR}" >&2
  exit 1
fi

# Try archives newest-first (names embed a UTC timestamp, so lexical order is
# chronological). Skip any archive whose checksum sidecar fails verification or
# which tar cannot list, so a partial/corrupt backup is never selected.
found_any=false
while IFS= read -r -d '' candidate; do
  found_any=true
  sidecar="${candidate}.sha256"
  if [[ -f "${sidecar}" ]]; then
    if ! ( cd "$(dirname "${candidate}")" && sha256sum -c "$(basename "${sidecar}")" >/dev/null ); then
      echo "Skipping ${candidate}: checksum verification failed." >&2
      continue
    fi
  fi
  if ! tar -tzf "${candidate}" >/dev/null 2>&1; then
    echo "Skipping ${candidate}: unreadable archive." >&2
    continue
  fi
  echo "Rolling back to ${candidate}..."
  if bash "${SCRIPT_DIR}/restore.sh" "${candidate}"; then
    exit 0
  fi
  echo "Restore from ${candidate} failed; trying next older backup." >&2
done < <(find "${BACKUP_DIR}" -maxdepth 1 -name 'alo-gateway-proxy-*.tar.gz' -print0 | sort -rz)

if [[ "${found_any}" == "false" ]]; then
  echo "ERROR: No backup archives found in ${BACKUP_DIR}" >&2
else
  echo "ERROR: No verified backup could be restored." >&2
fi
exit 1
