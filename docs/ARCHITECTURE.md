# ALO Gateway Architecture

## High-Level Component Map

1. **Presentation Layer (`com.example.gateway.ui` & `calling.ui`)**
   - Jetpack Compose Material 3 screens (`OverviewScreen`, `QueueScreen`, `SimsScreen`, `ApiHubScreen`, `SecurityScreen`, `CallingScreens`).
   - State driven by `GatewayViewModel` (`StateFlow` / `collectAsStateWithLifecycle`) backed by `AppContainer` constructor injection in `AloGatewayApp`.

2. **Background Service & Telephony Stack (`gateway.service`, `gateway.sms`, `gateway.telemetry`)**
   - `SmsGatewayService`: Foreground `dataSync` service registering an internal non-exported `BroadcastReceiver` (`smsControlReceiver` listening to `ACTION_DISPATCH_SMS` and `ACTION_SMS_STATUS_UPDATED`), Room DB `Flow` watcher (`pendingDispatchJobsFlow`), periodic central CRM heartbeat/polling loop, and `ConnectivityManager.NetworkCallback`.
   - `SmsDispatcher`: Validates permissions via `SmsPermissionChecker`, checks phone numbers and minute/hour rate limits, divides GSM-7/Unicode parts, and invokes `SmsManager` with `PendingIntent`s targeting `SmsStatusReceiver`.
   - `SmsStatusReceiver` & `SMSBroadcastReceiver`: Handle OS radio acks (`ACTION_SMS_SENT`), carrier receipts (`ACTION_SMS_DELIVERED`), and incoming SMS (`SMS_RECEIVED`), writing to Room and broadcasting internal status updates.
   - `SimInfoManager` + `DeviceTelemetryCollector`: Enumerates physical/eSIM subscriptions, MCC/MNC, operator strings, cellular radio tech, SIM readiness, and signal dBm levels behind `READ_PHONE_STATE`.

3. **Persistence & Cryptography (`gateway.data.local`, `gateway.security`)**
   - `AloGatewayDatabase` (Room v6): Offline-first transactional source of truth with explicit migrations (`MIGRATION_1_2` .. `MIGRATION_5_6`).
   - `KeystoreCryptoManager` & `GatewayPreferencesStore`: Android Keystore AES-GCM encryption for device tokens, HMAC secrets, E2EE passphrases, and local HTTP `x-api-key` storage.

4. **Embedded Control Center, OTP Router & WebRTC Calling**
   - `LocalHttpGatewayServer` + `ControlCenterHttpHandler` + `AloReEngine` + `FreeAiGatewayClient` + `ZeroCostOtpRouter`.
   - `AloCallingEngine` + `AloWebRtcClient` + `AloSignalingSocketClient` + `AloAudioRouter`.
