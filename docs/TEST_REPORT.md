> Historical report for the pre-remediation revision (2026-12-09). It does NOT verify the current Room v8/security changes. The latest CI run and migration tests are recorded in CRITICAL_SECURITY_REMEDIATION_REPORT.md; Android debug tests (including v6→v8 migration) and APK assembly passed in GitHub Actions at `18e93d8` (run 51718932204). Local execution remains unavailable because Java/Android SDK and a device are absent. This historical matrix is not a production release gate. See CRITICAL_SECURITY_REMEDIATION_REPORT.md.

# Verification & Test Report

**Build Timestamp**: 2026-12-09T04:21Z  
**Target SDK / Compile SDK / Min SDK**: `36` / `36` / `24`  
**Debug APK Output**: `app/build/outputs/apk/debug/app-debug.apk` (63 MB)

## Unit & Robolectric Suite (`:app:testDebugUnitTest`)

Executed with Robolectric 4.16.1 (`@Config(sdk = [36])`, offline cached `android-all-instrumented-16-robolectric-13921718-i7.jar`):

| Test Suite | Tests | Skipped | Failures | Errors |
|---|---:|---:|---:|---:|
| `com.example.GatewayCoreUnitTest` | 18 | 0 | 0 | 0 |
| `com.example.SmsGatewayRobolectricTest` | 5 | 0 | 0 | 0 |
| `com.example.ExampleRobolectricTest` | 1 | 0 | 0 | 0 |
| `com.example.ExampleUnitTest` | 1 | 0 | 0 | 0 |
| **Total** | **25** | **0** | **0** | **0** |

## Covered Assertions

- GSM-7 & Unicode SMS segmentation, E.164 normalization, retry backoff calculation.
- Android Keystore HMAC-SHA256 signing & credential masking, AES/E2EE payload encryption/decryption.
- `SmsLogEntity` / `SmsLogDao` & `SmsJobDao` Room v6 offline persistence and delivery status transitions.
- `PermissionManager` (`SmsPermissionChecker`) `SEND_SMS`, `RECEIVE_SMS`, `READ_PHONE_STATE`, and `POST_NOTIFICATIONS` checks before dispatch.
- `SimInfoManager` operator fallback, signal dBm classification (`EXCELLENT`..`NO_SIGNAL`), MCC/MNC formatting, radio tech mapping, and runtime permission enforcement.
- `SmsGatewayService` foreground lifecycle, dynamic `smsControlReceiver` (`BroadcastReceiver`) registration, and live `ACTION_SMS_STATUS_UPDATED` status handling.
- `ZeroCostOtpRouter`, `EmailSyntaxVerifier`, `FreeSmtpClient`, `AloReEngine`, `FreeAiGatewayClient`, `ControlCenterWebHtml`, and `AloCallingEngine`.
