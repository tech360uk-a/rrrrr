#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ARCHIVE="${1:-}"

if [[ -z "${ARCHIVE}" || ! -f "${ARCHIVE}" ]]; then
  echo "Usage: $0 <path-to-backup.tar.gz>" >&2
  exit 1
fi

# 1) Integrity: verify the .sha256 sidecar when one is present.
SIDECAR="${ARCHIVE}.sha256"
if [[ -f "${SIDECAR}" ]]; then
  ( cd "$(dirname "${ARCHIVE}")" && sha256sum -c "$(basename "${SIDECAR}")" >/dev/null ) || {
    echo "ERROR: checksum verification failed for ${ARCHIVE}; refusing to restore." >&2
    exit 1
  }
  echo "Checksum verified: ${ARCHIVE}"
else
  echo "WARNING: no .sha256 sidecar for ${ARCHIVE}; proceeding without integrity check." >&2
fi

# 2) Archive-member validation BEFORE extraction: only the known allowlisted
#    config files are restored, and path traversal / absolute paths are rejected.
members="$(tar -tzf "${ARCHIVE}")"
while IFS= read -r member; do
  case "${member}" in
    /*|..|./..|*../*|../*|*/..|*/../*)
      echo "ERROR: unsafe archive member '${member}'; refusing to restore." >&2
      exit 1
      ;;
    docker-compose.yml|nginx.conf|nginx.rendered.conf|.env.production|./docker-compose.yml|./nginx.conf|./nginx.rendered.conf|./.env.production)
      ;;
    *)
      echo "ERROR: unexpected archive member '${member}'; refusing to restore." >&2
      exit 1
      ;;
  esac
done <<< "${members}"

# 3) Stage extraction, validate the rendered nginx config there, and only then
#    install files. Production secrets are never overwritten unless the operator
#    explicitly sets FORCE_ENV_RESTORE=true.
STAGING="$(mktemp -d)"
trap 'rm -rf "${STAGING}"' EXIT
tar -xzf "${ARCHIVE}" -C "${STAGING}"

if [[ -f "${STAGING}/nginx.rendered.conf" ]]; then
  docker run --rm --add-host host.docker.internal:host-gateway \
    -v "${STAGING}/nginx.rendered.conf:/etc/nginx/conf.d/default.conf:ro" nginx:1.27-alpine nginx -t
fi

for f in docker-compose.yml nginx.conf nginx.rendered.conf; do
  if [[ -f "${STAGING}/${f}" ]]; then
    install -m 0644 "${STAGING}/${f}" "${SCRIPT_DIR}/${f}"
  fi
done

if [[ -f "${STAGING}/.env.production" ]]; then
  if [[ -f "${SCRIPT_DIR}/.env.production" && "${FORCE_ENV_RESTORE:-false}" != "true" ]]; then
    echo "Keeping existing .env.production (set FORCE_ENV_RESTORE=true to overwrite from backup)." >&2
  else
    install -m 0600 "${STAGING}/.env.production" "${SCRIPT_DIR}/.env.production"
  fi
fi

# 4) Bring the stack up. Without a rendered nginx config, deploy.sh renders and
#    validates it from the restored template/env first.
if [[ -f "${SCRIPT_DIR}/nginx.rendered.conf" ]]; then
  docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${SCRIPT_DIR}/.env.production" up -d --force-recreate
  bash "${SCRIPT_DIR}/health-check.sh"
else
  bash "${SCRIPT_DIR}/deploy.sh"
fi
