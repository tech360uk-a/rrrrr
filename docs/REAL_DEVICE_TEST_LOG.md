# Real Android Device & Physical SIM Acceptance Test Log

**Overall Status:** **BLOCKED — No physical Android handset, active SIM card, cellular modem, or ADB connection is available inside this cloud build environment.**

> Automated JVM/Robolectric tests verify simulated Android APIs only. They MUST NEVER be recorded as physical SIM or hardware verification.

## Test Execution Log (All Authorized Test Recipients Only)

| Test ID | Test Case | Device Model | Android Version | App Version | SIM Slot | Test Date | Expected Result | Actual Result | Evidence | Status |
|---|---|---|---|---|---|---|---|---|---|---|
| HW-01 | Production-signed APK installation | Pending physical phone | Pending | Pending signed release (`1.0` debug only today) | N/A | Pending | Installs cleanly with production signing key (no debug APK) | Not executed | None | **BLOCKED** |
| HW-02 | First app launch | Pending | Pending | Pending | N/A | Pending | Launches cleanly, initializes Room v8 & Keystore vault without crash | Not executed | None | **BLOCKED** |
| HW-03 | Runtime permission handling | Pending | Pending | Pending | N/A | Pending | Grants/handles denial cleanly for `SEND_SMS`, `RECEIVE_SMS`, `READ_PHONE_STATE`, `POST_NOTIFICATIONS` | Not executed | None | **BLOCKED** |
| HW-04 | SIM slot detection | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Accurate dual/single SIM slot detection and carrier MCC/MNC readout | Not executed | None | **BLOCKED** |
| HW-05 | SIM subscription identification | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Stable `subscriptionId` mapping across reboots and slot toggles | Not executed | None | **BLOCKED** |
| HW-06 | Manual phone number entry fallback | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Stores manual E.164 MSISDN when carrier does not publish line1Number | Not executed | None | **BLOCKED** |
| HW-07 | QR code pairing | Pending | Pending | Pending | N/A | Pending | Scans single-use `alo://enroll` QR session, binds node, rejects replay | Not executed | None | **BLOCKED** |
| HW-08 | Device authentication | Pending | Pending | Pending | N/A | Pending | Authenticates via Keystore-encrypted device token over strict HTTPS | Not executed | None | **BLOCKED** |
| HW-09 | Cloud connection | Pending | Pending | Pending | N/A | Pending | Outbound HTTPS polling/heartbeat succeeds with live Ubuntu backend | Not executed | None | **BLOCKED** |
| HW-10 | SMS sending through physical SIM | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Authorized recipient actually receives SMS sent from physical SIM | Not executed | None | **BLOCKED** |
| HW-11 | Incoming SMS reception | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | `SMSBroadcastReceiver` captures inbound carrier SMS and persists locally | Not executed | None | **BLOCKED** |
| HW-12 | Cloud message synchronization | Pending | Pending | Pending | N/A | Pending | Outbound statuses and inbound SMS synchronize accurately with backend | Not executed | None | **BLOCKED** |
| HW-13 | Delivery status reporting | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Separates `SENT` (radio accept) from `DELIVERED` (carrier PDU) including multipart aggregation | Not executed | None | **BLOCKED** |
| HW-14 | Network disconnection & recovery | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Queues locally during airplane/offline window and resumes on reconnect | Not executed | None | **BLOCKED** |
| HW-15 | Duplicate job prevention | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Atomic `IN_FLIGHT` claim + scoped idempotency prevent duplicate sends | Not executed | None | **BLOCKED** |
| HW-16 | Device revocation | Pending | Pending | Pending | N/A | Pending | Revoked device token is rejected immediately and cannot reconnect | Not executed | None | **BLOCKED** |
| HW-17 | Background operation & battery optimization | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Foreground `dataSync` service operates reliably under OEM Doze/battery rules | Not executed | None | **BLOCKED** |
| HW-18 | App restart recovery | Pending | Pending | Pending | Slot 0 / Slot 1 | Pending | Recovers pending jobs, moves ambiguous `IN_FLIGHT` claims to `UNKNOWN` without auto-resend | Not executed | None | **BLOCKED** |

## What the Owner Must Provide to Unblock

1. One or more physical Android phones (Android 10+ recommended, dual-SIM if testing multi-SIM routing).
2. Active SIM card(s) with SMS balance and authorized test recipient numbers.
3. Production-signed release APK (with owner-controlled upload keystore).
4. Live HTTPS backend endpoint deployed on the owner's Ubuntu server.
5. Captured screenshots/carrier SMS receipt photos, logcat extracts (redacted of tokens/secrets), and signed test dates per row above.
