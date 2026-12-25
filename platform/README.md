# ALO Gateway platform (independent cloud backend + portals)

This directory is the self-hostable cloud platform for the ALO Gateway Android
app. It has **no runtime dependency on any ALO Labs core service**: the Android
app talks to this backend over authenticated outbound HTTPS only (enrollment,
heartbeat, job polling, status reports, inbound SMS forwarding). No inbound
ports are ever opened toward phones.

## Stack

| Piece     | Technology                                   |
|-----------|----------------------------------------------|
| Backend   | NestJS + TypeScript (`backend/`)             |
| Database  | PostgreSQL 16 via Prisma (`backend/prisma/`) |
| Queues    | Redis 7 + BullMQ (worker in `backend/src/worker.ts`) |
| Frontend  | Next.js 14 customer portal + Super Admin (`frontend/`) |
| Edge      | Nginx TLS termination (`nginx/`)             |
| Certs     | Let's Encrypt (certbot on the host)          |

## Quick start (Ubuntu + Docker)

```bash
cd platform
cp .env.example .env        # fill real secrets (openssl rand -hex 32)
# optional first-run bootstrap: set SUPER_ADMIN_EMAIL / SUPER_ADMIN_PASSWORD
docker compose up -d --build
docker compose exec backend npx prisma migrate deploy   # (also runs automatically for backend)
docker compose exec backend npm run prisma:seed         # plans + optional super admin / owner contacts
```

The backend container runs `prisma migrate deploy` before starting the API.
An initial migration is committed at `backend/prisma/migrations/20261225000000_init/`
(generated from `schema.prisma`; SQL syntax validated with a PostgreSQL parser,
first live `migrate deploy` must still be exercised on staging).

Obtain certificates before starting nginx with HTTPS:

```bash
docker compose up -d postgres redis backend worker frontend   # nginx stopped until certs exist
certbot certonly --webroot -w ./nginx/html -d "$DOMAIN" --email "$CERTBOT_EMAIL" --agree-tos
# place/copy certs into the `certs` volume path /etc/letsencrypt/live/<DOMAIN>/
docker compose up -d nginx
```

## Environment (platform/.env)

- `POSTGRES_USER/PASSWORD/DB`, `DATABASE_URL`
- `REDIS_URL`
- `JWT_SECRET` — access-token signing secret (required, fail-fast if unset)
- `ENCRYPTION_KEY` — 32 bytes hex/base64 (`openssl rand -hex 32`); encrypts device
  secrets, webhook secrets, SMTP passwords at rest
- `CORS_ORIGINS` — comma-separated dashboard origins
- `SUPER_ADMIN_EMAIL/SUPER_ADMIN_PASSWORD` — seed only; remove after first seed
- `OWNER_PHONES` — comma-separated E.164 owner numbers for bootstrap; only
  SHA-256 hash + last 2 digits are stored, status starts `PENDING_VERIFICATION`
- `DOMAIN`, `CERTBOT_EMAIL`

## Android compatibility (existing contract, implemented exactly)

Base paths under `/api/internal/communication/`:

- `POST devices/enroll` — public; consumes a single-use enrollment/pairing
  token (SHA-256 checked), returns `deviceToken` + `deviceSecret` (stored
  hashed/encrypted server-side), 90-day expiry, device policy.
- `POST devices/heartbeat` — Bearer device token + `X-ALO-Device-Id/Timestamp/Signature`
  (HMAC `deviceId:timestamp:heartbeat`, ±5 min).
- `POST devices/token/rotate`, `POST devices/revoke` — Bearer device token.
- `GET jobs/poll?deviceId&limit` — assigns QUEUED messages to this device and
  returns them as `RemoteSmsJobDto`.
- `POST jobs/{jobId}/status` — signed `deviceId:jobId:status:timestamp`;
  monotonic mapping `in_flight/submitted → SENDING`, `sent → SENT`,
  `delivered → DELIVERED`, `unknown → UNKNOWN`, `rate_limited → QUEUED`.
- `POST devices/inbound` — deduplicated by (device, messageId); STOP/START
  auto-applies consent suppression/opt-in.

Public hub API under `/api/communication/v1/` (`health`, `usage`, `sms/send`,
`email/send`, `otp/send`, `otp/verify`) requires a scoped customer API key
(`x-api-key` or `Authorization: Bearer alo_live_…`). Keys are high-entropy,
shown once, stored as SHA-256, with scopes, expiry, rotation, revocation,
per-key rate limiting (600/min), and audit logging.

## Core flows

1. **Register** → user + personal organization (FREE plan) → login → JWT.
2. **API key** → created in dashboard with scopes → shown once → used by apps.
3. **Pair device** → dashboard creates a 10-minute single-use pairing token →
   QR payload `{clusterUrl, enrollmentToken, organizationId, deviceName}` (the
   exact format the Android app's `QrProvisioningManager` already parses; no
   permanent credential in the QR) → app enrolls → device-specific token+secret.
4. **Send SMS** → API/dashboard validates phone, suppression, and monthly plan
   quota → message `QUEUED`→(device poll/worker)→`ASSIGNED`→ device reports
   `SENDING/SENT/DELIVERED|UNKNOWN|FAILED` → webhooks fan out per transition.
5. **Campaigns** → contacts/groups/templates → launch rechecks consent +
   suppression per contact server-side, caps at remaining quota, reports
   created/skipped counts in the audit log; pause/resume/cancel; scheduled
   launches via the worker tick; completion webhook.
6. **OTP** → 6-digit code, SHA-256 challenge hash, 10-min expiry, 5 attempts,
   30 s recipient cooldown, 5/hr recipient, 100/hr organization; delivered by
   device SMS or configured SMTP. Codes are never logged or returned.
7. **Super Admin** → platform overview, organizations/users/plans, SMTP and
   integration secrets (write-only, encrypted), owner-contact verification
   (explicit action only), immutable audit log.

## Tenancy

Every organization-owned row carries `organizationId`. The auth guard resolves
exactly one principal (device token, API key, or user JWT + membership) and
every service query is scoped by the resolved organization. Cross-tenant IDs
return 404. Membership roles (OWNER/ADMIN/MEMBER) gate member/device admin.

## Development

```bash
cd backend && npm install && npx prisma generate && npm run typecheck && npm test && npm run build
cd frontend && npm install && npm run typecheck && npm run build
```

CI (`.github/workflows/platform-ci.yml`) runs backend typecheck/tests/build,
frontend typecheck/build, and Docker image smoke builds on changes under
`platform/`.

## Backup / restore

- `deploy/ubuntu/backup-platform.sh` — `pg_dump` + config archive, atomic
  writes with `.sha256` sidecars, retention pruning.
- `deploy/ubuntu/restore-platform.sh <dump>` — **isolated** restore test into a
  throwaway database by default (production untouched); production restore
  requires `CONFIRM_RESTORE=restore-production` + `FORCE_DB_RESTORE=true` and
  writes a safety dump first. See `docs/PRODUCTION_STATUS.md` for gate status.
