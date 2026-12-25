> ARCHIVED HISTORICAL MATRIX: these PASS values refer to an earlier pre-remediation build, not the current branch. The current branch is NOT production-ready. See [CRITICAL_SECURITY_REMEDIATION_REPORT.md](CRITICAL_SECURITY_REMEDIATION_REPORT.md).

# ALO Gateway Production Handover Matrix

| Subsystem | Status | Verification / Notes |
|---|---|---|
| Android Kotlin/Compose Build (`assembleDebug`) | **PASS** | Compiled cleanly with Gradle (`compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`). |
| Unit & Robolectric Tests (`testDebugUnitTest`) | **PASS** | **32/32 tests passing** — covers OTP routing, SMTP/RFC822 formatting, AloRE blueprints, WebRTC domain rules, Room `SmsLogDao`/`SmsJobDao`, `PermissionManager`, `SimInfoManager`, `SmsGatewayService` + `BroadcastReceiver`, QR provisioning/encoder, SIM telemetry dashboard, Delivery Reports tab, and SMS Dispatch Console. |
| SIM Telemetry Dashboard (`SimsScreen`) | **PASS** | Live signal strength (`dBm` + 4-bar meter), carrier info (`MCC/MNC`, radio tech, Physical/eSIM), roaming warning banner, per-SIM dispatch caps, and slot routing controls. |
| QR Provisioning & Enrollment (`EnrollmentScreen`, `QrProvisioningManager`) | **PASS** | Supports `alo://enroll` deep links, HTTPS cluster QR/JSON parsing, pure-Kotlin ISO/IEC 18004 QR matrix rendering, Keystore-backed node registration, and opt-in secret pairing QR. |
| Real-Time Delivery Reports & SMS Dispatch Console | **PASS** | Live `Sent` / `Delivered` / `Failed` / `Pending` reporting tab with carrier timestamps and per-item/bulk retry triggers, plus dedicated single/batch SMS dispatch console with E.164 validation, GSM-7/UCS-2 editor, SIM slot selector, and queue management. |
| `SimInfoManager` & `DeviceTelemetryCollector` | **PASS** | Enumerates dual/eSIM subscriptions, MCC/MNC, operator strings, radio tech, SIM state, signal dBm + quality label; gated cleanly behind `READ_PHONE_STATE`. |
| `SmsGatewayService` + `BroadcastReceiver` | **PASS** | Foreground `dataSync` service equips non-exported `smsControlReceiver` for `ACTION_DISPATCH_SMS` and live `ACTION_SMS_STATUS_UPDATED` capture, Room queue Flow watcher, and `NetworkCallback`. |
| Offline `sms_logs` & Runtime Permissions | **PASS** | `AloGatewayDatabase` v6 persists `sms_logs`; `PermissionManager` implements `SmsPermissionChecker.verifyAccessBeforeSend()`. |
| Production Hardening (TLS, Backups, ProGuard) | **PASS** | Strict HTTPS-only `network_security_config.xml`, cloud-backup/device-transfer exclusions in `data_extraction_rules.xml` and `backup_rules.xml`, and R8/ProGuard keep rules in `proguard-rules.pro`. |
| GitHub CI Workflow (`.github/workflows/android-ci.yml`) | **PASS (Ready)** | Runs `testDebugUnitTest` + `assembleDebug` on Ubuntu runners. Pushing requires initializing Git + remote credentials outside this sandbox. |
| Ubuntu TLS Proxy Scripts (`deploy/ubuntu/*`) | **PASS (Prepared)** | Scripts written (`deploy.sh`, `update.sh`, `backup.sh`, `restore.sh`, `rollback.sh`, `health-check.sh`, `docker-compose.yml`, `nginx.conf`). Execution requires target Ubuntu host with Docker. |
| Physical SIM SMS Radio & Carrier Delivery | **BLOCKED (No Hardware)** | Container has no cellular baseband/SIM modem; `PendingIntent` SENT/DELIVERED carrier receipts require manual verification on physical dual-SIM Android hardware. |
| External ALO CRM Web App / Coturn / GitHub Remote | **BLOCKED (External)** | Workspace contains Android project only (no `.git`, no `gh` auth, no external CRM repo, no Ubuntu SSH access). |
