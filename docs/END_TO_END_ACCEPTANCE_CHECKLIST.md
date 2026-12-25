# End-to-End Production Acceptance, Security & DR Checklist

**Release Decision:** **BLOCKED — NOT PRODUCTION-READY.**

Only this Android client repository exists inside the current build workspace. There is no independent NestJS/Next.js backend repository, no Ubuntu server SSH access, no Docker daemon, no DNS/TLS domain, no production upload keystore, and no physical Android handset/SIM.

## 1. Live Ubuntu Server Deployment Checklist (Section 31C)

| Check | Status | Notes / Missing Resource |
|---|---|---|
| Ubuntu OS, CPU, RAM, disk verification | **BLOCKED** | Requires SSH access to owner's actual Ubuntu server |
| DNS & domain connectivity | **BLOCKED** | Owner must supply domain and DNS A/AAAA records |
| Firewall (`ufw` 80/443 only; DB/Redis closed) | **BLOCKED** | Requires live Ubuntu host |
| Docker, Docker Compose, Nginx, TLS cert | **BLOCKED** | Scripts prepared in `deploy/ubuntu/` (`deploy.sh`, `nginx.conf`, `docker-compose.yml`); live run requires host |
| Backend API, Customer Dashboard, Super Admin Dashboard | **BLOCKED** | Independent backend repository (`alo-gateway-platform`) is not present in this workspace |
| PostgreSQL, Redis, Worker process | **BLOCKED** | Requires independent backend + Docker host (`owner_contacts` SQL schema prepared in `deploy/ubuntu/sql/001_owner_contacts_bootstrap.sql`) |
| Android device connection & health endpoints | **BLOCKED** | Requires live HTTPS backend + physical device |
| Logs, persistent storage & automated backup cron | **BLOCKED** | Scripts prepared (`backup.sh`, `restore.sh`, `health-check.sh`); live test requires host |

## 2. End-to-End 26-Step Production Acceptance Workflow (Section 31D)

All 26 steps are **BLOCKED** until the independent backend, Ubuntu host, signed APK, and physical SIM device are provisioned. Never mark a workflow passed from a single API call or mock test.

1. Register a new customer — **BLOCKED** (no backend)
2. Verify customer email — **BLOCKED** (no backend / SMTP)
3. Generate a Cloud API key — **BLOCKED** (no backend; Android app must never mint Cloud API keys)
4. Download the official signed APK — **BLOCKED** (debug APK only; no production upload keystore)
5. Install the app on a real Android phone — **BLOCKED** (no hardware)
6. Generate a QR pairing session — **BLOCKED** (no backend)
7. Scan the QR code — **BLOCKED** (no hardware)
8. Register the device — **BLOCKED** (no backend + hardware)
9. Confirm the device is online — **BLOCKED** (no backend + hardware)
10. Detect the physical SIM — **BLOCKED** (no hardware)
11. Send an SMS through the Cloud API — **BLOCKED** (no backend)
12. Verify the SMS was actually sent through the physical SIM — **BLOCKED** (no hardware)
13. Synchronize the message status — **BLOCKED** (no backend + hardware)
14. Receive an incoming SMS — **BLOCKED** (no hardware)
15. Verify incoming SMS synchronization — **BLOCKED** (no backend + hardware)
16. Configure a CRM webhook — **BLOCKED** (client UI/HMAC implemented; live E2E blocked)
17. Confirm webhook signature validation — **BLOCKED** (unit-tested only; live CRM receiver missing)
18. Import consented test contacts — **BLOCKED** (no backend/dashboard)
19. Create a test campaign — **BLOCKED** (no backend/dashboard)
20. Verify suppression enforcement — **BLOCKED** (no backend/dashboard)
21. Complete a controlled campaign test — **BLOCKED** (no backend + hardware)
22. Review customer analytics — **BLOCKED** (no backend/dashboard)
23. Revoke an API key — **BLOCKED** (no backend)
24. Confirm revoked key is rejected — **BLOCKED** (no backend)
25. Revoke a device — **BLOCKED** (no backend)
26. Confirm device cannot reconnect — **BLOCKED** (no backend + hardware)

## 3. Security Acceptance Matrix (Section 31E)

| Item | Status | Evidence / Remaining Action |
|---|---|---|
| Keystore fail-closed credential encryption | **PARTIAL** | Implemented in `KeystoreCryptoManager.kt` (no `RAW:` plaintext fallback); covered in `SecurityHardeningRobolectricTest.kt` (CI verified on prior branch; run live on device) |
| HTTPS-only CRM origin isolation & redirect blocking | **PARTIAL** | Implemented in `AloNetworkClient.kt`, `WebhookDispatcher.kt`; `Authorization`, `X-API-Key`, `X-ALO-Auth-Token`, `X-ALO-Signature`, `Cookie` redacted from logs |
| Loopback-only local HTTP server & resource bounds | **PARTIAL** | Bound to `127.0.0.1`, capped sockets/headers/body; live DoS/fuzz testing pending |
| Project-scoped authorization & idempotency | **PARTIAL** | Room v8 composite index `(idempotencyScope, idempotencyKey)` + org/project-scoped OTP lookup; live backend isolation pending |
| Server-side authentication & org isolation | **BLOCKED** | Requires independent cloud backend |
| API key / device revocation & QR replay protection | **BLOCKED** | Requires independent cloud backend + device |
| Rate limit, SQLi, XSS, CSRF, SSRF live testing | **BLOCKED** | Requires deployed cloud backend + staging scan |
| Owner contact bootstrap secret exposure check | **PASS (Workspace)** | Real owner phone numbers are NOT hardcoded in APK source, XML, `.env.example`, SQL, or bootstrap scripts |
| Immutable audit log trigger verification | **PARTIAL** | Trigger defined in `deploy/ubuntu/sql/001_owner_contacts_bootstrap.sql`; live PostgreSQL execution pending |
| Database backup & restore test | **BLOCKED** | Requires live PostgreSQL instance |

## 4. Backup & Disaster Recovery (Section 31F)

- **Prepared Scripts**: `deploy/ubuntu/backup.sh`, `deploy/ubuntu/restore.sh`, `deploy/ubuntu/rollback.sh`, `deploy/ubuntu/update.sh` (syntax-checked only).
- **Status**: **BLOCKED** — A backup is NOT verified until an automated PostgreSQL backup is restored into an isolated test database and row counts + checksums match.
- **Still Required**: Automated off-server encrypted backup target (S3/B2/rsync+age), retention policy enforcement, Redis AOF/RDB recovery test, configuration backup, and signed APK release archive.

## 5. Production Release Artifact Status (Section 31G)

| Artifact | Current Value | Production Gate |
|---|---|---|
| Android `applicationId` | `com.aistudio.alogateway.kxrtvm` | **PARTIAL** — stable within AI Studio; migrate to final ALO-owned ID before Play/public release |
| Version | `versionCode = 1`, `versionName = "1.0"`, `minSdk = 24`, `targetSdk = 36` | Present |
| Build Artifact | `app/build/outputs/apk/debug/app-debug.apk` (63 MB) | **DEBUG-SIGNED — NEVER publish as production release** |
| Debug APK SHA-256 | `192894d3a278c80d9992bbed3f7712e40135d37000be890ea1a43c0637849633` | Debug artifact only |
| Production-Signed Release APK | Not generated | **BLOCKED** (requires owner-controlled keystore + `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) |
| Room Database Migration Version | `version = 8` | Present (`MIGRATION_1_2` .. `MIGRATION_7_8`) |
| Backend / Cloud API Version | Not present in workspace | **BLOCKED** |
