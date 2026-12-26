> **DEPRECATED / ARCHIVED:** Do not deploy this directory. The single canonical standalone backend is **`platform/`** (NestJS + Prisma + PostgreSQL + BullMQ + Redis + Next.js). See [`DEPRECATED.md`](./DEPRECATED.md), `platform/README.md`, and `QUICKSTART_INTEGRATION.md`.

# ALO Gateway Platform (Legacy Prototype — Deprecated)

Standalone, zero-dependency Node.js (>=20) cloud platform implementing the ALO Gateway API contract, PostgreSQL production schema (all 28 entities), Docker Compose stack (`nginx`, `api`, `worker`, `postgres`, `redis`), Customer & Super Admin dashboards, Cloud API keys, single-use QR pairing, atomic SMS job claiming, STOP/START/HELP suppression enforcement, HMAC-SHA256 webhooks, and protected owner contact bootstrap.

> **Honest Status:** Automated local integration tests run against an isolated in-memory/file store on `127.0.0.1`. Live PostgreSQL/Redis/Ubuntu deployment, external OTP/SMTP delivery, production APK signing, and physical SIM SMS delivery remain **BLOCKED** until deployed on the owner's Ubuntu server with real credentials and hardware.

## Quick Verification

```bash
cd alo-gateway-platform
npm test
```

## Ubuntu Docker Compose Deployment

```bash
cp .env.example .env
chmod 600 .env
# Set POSTGRES_PASSWORD, OWNER_BOOTSTRAP_CONTACTS, and real provider credentials.
docker compose up -d --build
```

Only ports `80/443` are published via Nginx; PostgreSQL and Redis remain strictly internal on the Docker bridge network.

## Security Guarantees

- Password hashing with `scrypt` + per-user random salt + timing-safe comparison.
- Refresh token rotation (old tokens immediately revoked).
- Server-generated Cloud API keys (`alo_live_*`), SHA-256 hashed at rest, scoped permissions, one-time plaintext return, instant revocation.
- Single-use, expiring QR pairing sessions with replay protection (`409 Conflict`).
- Strict organization isolation on all customer routes.
- Atomic outbound SMS job claiming + `Idempotency-Key` fingerprint conflict detection (`409`).
- Inbound `STOP` / `UNSUBSCRIBE` / `START` enforcement + campaign consent gate.
- HTTPS-only webhooks with SSRF IP/host blocklist and HMAC-SHA256 timestamped signatures.
- Protected owner contact bootstrap (`OWNER_BOOTSTRAP_CONTACTS` env var only, zero hardcoded phone numbers), independent SHA-256 OTP verification, explicit owner authorization before admin role assignment, and append-only immutable audit logs.
- Release metadata endpoint (`/api/v1/releases/latest`) rejects unverified or debug APKs (`503 BLOCKED`).
