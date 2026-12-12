# ALO Gateway (Android SMS Gateway, Zero-Cost OTP Router & WebRTC Calling Client)

**ALO Gateway** is a private, Android-first Kotlin + Jetpack Compose application serving as a SIM gateway node, zero-cost multi-company OTP router, embedded Web Control Center (`AloRE Engine` + free AI gateway connector), and WebRTC voice/video counselor calling client for ALO Labs products.

## Implemented Android Modules

- **SMS Gateway & Delivery Pipeline**
  - `SmsGatewayService`: Foreground `dataSync` service (`android.permission.FOREGROUND_SERVICE_DATA_SYNC`) equipped with an internal `BroadcastReceiver` (`ACTION_DISPATCH_SMS`, `SmsDispatcher.ACTION_SMS_STATUS_UPDATED`), reactive Room queue watcher, and `ConnectivityManager.NetworkCallback` network-recovery polling.
  - `SmsDispatcher` & `SmsStatusReceiver`: Dispatches outbound single/multipart SMS via `SmsManager`, binds `PendingIntent`s (`ACTION_SMS_SENT` / `ACTION_SMS_DELIVERED`), strictly separates radio acceptance (`SENT`) from carrier confirmation (`DELIVERED`), enforces per-minute/per-hour rate limits, and logs offline delivery transitions.
  - `SMSBroadcastReceiver`: Captures inbound cellular SMS (`SMS_RECEIVED`), normalizes phone numbers, detects opt-out keywords (`STOP`, etc.), and persists deduplicated inbound records to Room.
- **SIM & Device Telemetry**
  - `SimInfoManager`: Inspects active physical & eSIM slots, slot indices, operator names, MCC/MNC codes, roaming status, cellular radio type (`5G NR` / `4G LTE` / `3G` / `2G`), SIM state, signal bar level, and dBm quality classification (`EXCELLENT` .. `NO_SIGNAL`).
  - `DeviceTelemetryCollector`: Combines `SimInfoManager` with battery and network capabilities to update local `sim_configs` and construct remote telemetry DTOs.
  - `PermissionManager` (`SmsPermissionChecker`): Enforces `SEND_SMS`, `RECEIVE_SMS`, `READ_PHONE_STATE`, and Android 13+ `POST_NOTIFICATIONS` checks prior to radio operations.
- **Offline Storage (`AloGatewayDatabase`, Room v6)**
  - Stores `sms_jobs`, `sms_logs`, `inbound_sms`, `sim_configs`, `audit_logs`, `webhook_endpoints`, `webhook_deliveries`, `sender_channels`, `otp_records`, `ai_gateways`, `alore_blueprints`, `bound_projects`, `call_records`, `call_callbacks`, and `call_timeline_events`.
- **Zero-Cost Multi-Company OTP Router & Embedded Control Center**
  - `ZeroCostOtpRouter` + `FreeSmtpClient` + `EmailSyntaxVerifier`: Routes verification OTPs privately across company-scoped WhatsApp bridge URLs, Android SIM slots, or direct STARTTLS Gmail/SMTP without commercial SMS/OTP fees.
  - `LocalHttpGatewayServer` + `ControlCenterHttpHandler` + `AloReEngine` + `FreeAiGatewayClient`: Runs a local LAN HTTP server (`127.0.0.1` / private LAN) exposing `/v1/*` APIs and embedded web Control Center authenticated with `x-api-key` + HMAC-SHA256 signatures.
- **ALO App-to-App Voice & Video Calling (`AloCallingEngine`, `AloWebRtcClient`, `AloSignalingSocketClient`)**
  - Branch-isolated student/counselor WebRTC calling, Dhaka Sunday–Thursday working-hours schedule, SLA escalation (`MANAGER_ESCALATED`, `CEO_ESCALATED`, `GLOBAL_ALARM`), and turn credential expiry checks.

## Verification & Known External Blockers

- **Android Compilation & Unit/Robolectric Tests**: Verified locally via Gradle (`assembleDebug` + `testDebugUnitTest`). See [`docs/PRODUCTION_HANDOVER.md`](docs/PRODUCTION_HANDOVER.md) for exact command results.
- **External / Hardware Scope Not Executed in Build Sandbox**:
  - No separate backend CRM web repository exists in this workspace (endpoints are consumed over HTTPS/WSS or hosted via local LAN reverse proxy).
  - Real carrier SIM `SEND_SMS` / `DELIVERED` PDU transmission requires physical Android device + active SIM card.
  - GitHub push and Ubuntu SSH deployment require operator credentials and target host access (see [`deploy/ubuntu/`](deploy/ubuntu/) and [`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml)).

## Quick Build

```bash
chmod +x gradlew
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```
