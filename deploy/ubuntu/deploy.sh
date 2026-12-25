#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${SCRIPT_DIR}/.env.production"

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "ERROR: ${ENV_FILE} not found. Copy .env.production.example and configure domains/upstreams." >&2
  exit 1
fi

set -a
# shellcheck source=/dev/null
source "${ENV_FILE}"
set +a

for var in ALO_PRIMARY_DOMAIN ALO_GATEWAY_UPSTREAM_IP ALO_GATEWAY_UPSTREAM_PORT ALO_GATEWAY_HEALTH_API_KEY; do
  [[ -n "${!var:-}" ]] || { echo "ERROR: $var is required" >&2; exit 1; }
done
[[ "${ALO_GATEWAY_SECURE_TUNNEL_ACK:-false}" == "true" ]] || {
  echo "ERROR: Only an authenticated secure tunnel terminating at Android loopback is supported." >&2
  exit 1
}
[[ "${ALO_PRIMARY_DOMAIN}" =~ ^[A-Za-z0-9.-]+$ && "${ALO_GATEWAY_UPSTREAM_IP}" =~ ^[A-Za-z0-9.-]+$ ]] || {
  echo "ERROR: Invalid domain or tunnel host" >&2; exit 1
}
[[ "${ALO_GATEWAY_UPSTREAM_PORT}" =~ ^[0-9]+$ ]] || {
  echo "ERROR: Invalid upstream port" >&2; exit 1
}
(( ALO_GATEWAY_UPSTREAM_PORT >= 1 && ALO_GATEWAY_UPSTREAM_PORT <= 65535 )) || {
  echo "ERROR: Invalid upstream port" >&2; exit 1
}
command -v docker >/dev/null 2>&1 || { echo "ERROR: docker is required." >&2; exit 1; }
command -v envsubst >/dev/null 2>&1 || { echo "ERROR: gettext-base (envsubst) is required." >&2; exit 1; }

RENDERED_CONF="${SCRIPT_DIR}/nginx.rendered.conf"
TMP_CONF="$(mktemp "${SCRIPT_DIR}/.nginx.XXXXXX")"
trap 'rm -f "${TMP_CONF}"' EXIT
# Single quotes are intentional: envsubst (not the shell) expands these variables.
# shellcheck disable=SC2016
envsubst '${ALO_GATEWAY_UPSTREAM_IP} ${ALO_GATEWAY_UPSTREAM_PORT}' < "${SCRIPT_DIR}/nginx.conf" > "${TMP_CONF}"
docker run --rm --add-host host.docker.internal:host-gateway \
  -v "${TMP_CONF}:/etc/nginx/conf.d/default.conf:ro" nginx:1.27-alpine nginx -t
mv "${TMP_CONF}" "${RENDERED_CONF}"

docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${ENV_FILE}" pull
docker compose -f "${SCRIPT_DIR}/docker-compose.yml" --env-file "${ENV_FILE}" up -d --remove-orphans

echo "Deployment launched. Running health verification..."
bash "${SCRIPT_DIR}/health-check.sh"
