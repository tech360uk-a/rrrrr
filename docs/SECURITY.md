# Security model and release limitations

## Local API

`LocalHttpGatewayServer` binds **only to 127.0.0.1**. It serves plain HTTP on the device, not on a LAN or VPN interface. Requests to `/v1/*` and `/health` require a Keystore-protected `x-api-key` (or `Authorization: Bearer`). This server does **not** validate HMAC request signatures and does not issue browser sessions; the built-in Control Center stores its operator-entered key in browser sessionStorage. Its HTML shell is available without credentials, but APIs are not. Do not expose this service directly to an untrusted network. Remote access requires an operator-managed authenticated encrypted tunnel terminating at Android loopback, plus TLS at any public-facing endpoint. Do not send the master key through a plaintext LAN hop.

A project key is scoped to its project/company. Project keys cannot access SIM inventory, AI/Control Center administrative routes, or unassigned inbound SMS. OTP challenges are scoped to organization, company and project. The operator UI no longer displays generated OTP codes; obtain the code from the recipient channel. The master key is privileged; distribute only project keys where possible. The gateway does not provide per-browser session revocation or rate-limited login attempts. An externally configured proxy must also enforce access controls. The on-device app operator can still access all local data.

## Stored credentials

`KeystoreCryptoManager` uses Android Keystore AES-GCM. Failure to encrypt throws instead of writing plaintext. Legacy `RAW:` values are not accepted as credentials. Application startup purges legacy plaintext preferences and disables/clears affected Room project, sender, webhook and AI records on startup; an operator must re-enter or rotate those credentials. Keystore key loss requires re-enrollment/re-entry; ciphertext is not recoverable. Plain SMS bodies and numbers in Room are **not encrypted at rest** by this Keystore layer. Protect physical devices and backups accordingly.

## Remote requests

CRM Retrofit requests use the configured HTTPS base URL. AI, GitHub, WhatsApp and WSS signaling use separate OkHttp clients preserving their own destinations. Automatic redirects are disabled on credential-bearing clients. Device-to-CRM `X-ALO-*` HMAC headers exist on specific signed telemetry/status routes; this is distinct from the local API's key authentication. Webhooks use their own HMAC signing secret. Credentials for configured third-party endpoints are sent only to their configured URL, subject to that destination's trustworthiness.

## SMS delivery

Jobs are conditionally claimed as `IN_FLIGHT` before `SmsManager`. An interrupted or ambiguous submission is `UNKNOWN` and is **not** automatically retried. Per-segment radio and delivery outcomes are stored in Room and aggregated; a missing callback is not counted as success. Stale radio reports become `UNKNOWN` after 30 minutes, and unconfirmed carrier delivery after 24 hours. Carrier delivery and at-most-once effects across modem/OS crashes still require physical-device verification; there is no transactional guarantee across Room and the cellular modem.

See [CRITICAL_SECURITY_REMEDIATION_REPORT.md](CRITICAL_SECURITY_REMEDIATION_REPORT.md) for verification status and remaining risks.
