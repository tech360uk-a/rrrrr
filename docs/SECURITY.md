# Security & Policy Compliance Notes

1. **Keystore & Secrets Hygiene**
   - `KeystoreCryptoManager` protects device tokens, HMAC signing secrets, SMTP secrets, AI gateway keys, and E2EE passphrases in `GatewayPreferencesStore`.
   - `LocalHttpGatewayServer` requires `x-api-key` authentication for privileged endpoints and never embeds secrets inside generated HTML (`ControlCenterWebHtml` prompts operator input stored in browser `sessionStorage`).
   - All production `.env` templates omit real credentials; API keys must be supplied at deployment runtime.

2. **Private Access Controls & Branch Isolation**
   - Outbound/inbound telephony APIs sign requests with `X-ALO-Device-Id`, `X-ALO-Timestamp`, and HMAC-SHA256 `X-ALO-Signature`.
   - `AloCallingEngine.canAccessStudentRecord()` enforces strict branch-level authorization for counselor sessions and restricts sensitive calling governance mutation to `CallingRole.OWNER`.
   - `AloCallingEngine.isAllowedProjectUrl()` blocks cleartext public URLs while permitting local RFC-1918 LAN HTTP for self-hosted `https-portal` relays.

3. **Runtime Permissions & Google Play Compliance**
   - Only least-privilege SMS/telephony/calling permissions are declared in `AndroidManifest.xml`.
   - `SmsGatewayService` declares explicit `android:foregroundServiceType="dataSync"` and internal `BroadcastReceiver` registration uses `ContextCompat.RECEIVER_NOT_EXPORTED`.
   - `PermissionManager` checks runtime permissions before accessing cellular SMS or `SubscriptionManager` APIs.
