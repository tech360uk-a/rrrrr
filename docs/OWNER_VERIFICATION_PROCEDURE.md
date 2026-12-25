# Owner Contact Bootstrap & Independent Verification Procedure

**Current Verification Status:** **BLOCKED (`PENDING_VERIFICATION`)** — No external OTP/SMS delivery provider credentials or live PostgreSQL/Ubuntu server are connected in this build environment.

## Security & Privacy Rules

1. **Never hardcode owner phone numbers** in APK source/resources, frontend JavaScript, public API responses, `.env.example`, or committed Git files.
   - *Remediation verified (2026-12-25):* The previously hardcoded owner hotline constant in `AloCallingEngine.kt`, `CallingScreen.kt`, and `GatewayCoreUnitTest.kt` has been removed and replaced with validated server-delivered `CallGovernancePolicy.urgentHotlineE164`. A SHA-256 regression test in `GatewayCoreUnitTest` now fails the build if either owner number reappears in `app/src/main/`. *Remaining owner action:* This sandbox has no `.git` history; review/purge any prior exposure in `https://github.com/tech360uk-a/rrrrr.git` history and discard older debug APKs.
2. Store initial owner contacts strictly inside the target server's root-protected `/deploy/ubuntu/.env.production` (`chmod 600`), under `OWNER_BOOTSTRAP_CONTACTS` (comma-separated Bangladesh local `01XXXXXXXXX` or international `+8801XXXXXXXXX` values).
3. All records normalize to strict E.164 format (`+8801XXXXXXXXX`) before insertion.
4. Initial state for every seeded contact is strictly:
   - `verification_status = 'PENDING_VERIFICATION'`
   - `admin_authorized = FALSE` (phone number alone NEVER grants admin access)
   - `marketing_consent = FALSE` (owner contacts are NOT blanket SMS marketing recipients)
5. Never expose OTP codes in logs, API error bodies, or audit entries — store only SHA-256 hashes with short TTL and bounded retry counts.
6. Every state change writes an immutable row to `owner_contact_audit_logs` (PostgreSQL triggers block `UPDATE` and `DELETE`).

## Initial Owner Contacts State Table

| Slot | Stored Format | Initial Status | Admin Role Authorized | Marketing Consent | Current Verification |
|---|---|---|---|---|---|
| Initial Owner Contact 1 | Normalized `+8801XXXXXXXXX` (supplied via protected `OWNER_BOOTSTRAP_CONTACTS`) | `PENDING_VERIFICATION` | `false` | `false` | **BLOCKED (OTP provider unconfigured)** |
| Initial Owner Contact 2 | Normalized `+8801XXXXXXXXX` (supplied via protected `OWNER_BOOTSTRAP_CONTACTS`) | `PENDING_VERIFICATION` | `false` | `false` | **BLOCKED (OTP provider unconfigured)** |

## 1. Idempotent Server Bootstrap Procedure

On the owner-controlled Ubuntu server:

```bash
cd deploy/ubuntu
cp .env.production.example .env.production
chmod 600 .env.production
# Edit .env.production and set DATABASE_URL and OWNER_BOOTSTRAP_CONTACTS securely.

# Validate syntax and E.164 normalization without writing to PostgreSQL:
bash bootstrap-owner-contacts.sh --dry-run

# Apply schema + idempotently seed contacts (safe to rerun; never overwrites verified records):
bash bootstrap-owner-contacts.sh
```

Logs print only `sha256_prefix` fingerprints — never full phone numbers or OTP codes.

## 2. Automated OTP Verification (Once Provider Is Configured)

1. Configure a real outbound SMS/OTP provider inside server-side secrets (never committed).
2. Issue an independent 6-digit random OTP per contact with 5–10 minute expiry and max 5 attempts; store only `SHA-256(salt + otp)` in `owner_contacts.otp_hash`.
3. Log `OTP_ISSUED` (fingerprint only, zero OTP plaintext) in `owner_contact_audit_logs`.
4. Verify with constant-time hash comparison; on success, atomically set `verification_status = 'VERIFIED'`, `verified_at = NOW()`, clear `otp_hash`, and append `OTP_VERIFIED`.

## 3. Manual Fallback Verification Procedure (When OTP Provider Is Unavailable / BLOCKED)

Use this **only** while automated OTP delivery is unconfigured:

1. Out-of-band identity verification: Confirm control of **each** owner phone number independently via direct live voice call or signed carrier ownership proof by an authorized company director (two-person verification recommended).
2. Record a **temporary manual verification** strictly in PostgreSQL inside a transaction, setting `verification_status = 'VERIFIED'`, `verified_at = NOW()`, and appending `MANUAL_VERIFICATION_RECORDED` to `owner_contact_audit_logs` with the verifier's actor ID and ticket reference (never log any codes).
3. Repeat automated OTP verification once the production SMS gateway / OTP provider is live.

## 4. Explicit Owner Authorization Gate for Privileged Roles

Even after `verification_status = 'VERIFIED'`, `admin_authorized` remains `FALSE` until:

1. An authenticated existing owner/Super Admin approves the privileged role assignment via an explicit MFA-protected action.
2. PostgreSQL enforces `chk_admin_requires_verified` (rejects `admin_authorized = TRUE` unless `verification_status = 'VERIFIED'` AND `admin_authorized_by IS NOT NULL`).
3. An `ADMIN_ROLE_AUTHORIZED` audit row records who authorized the role and when.

## 5. Contact Replacement & Recovery Procedure

1. Insert the new replacement contact via the bootstrap/admin flow as `PENDING_VERIFICATION`.
2. Independently verify the **new** contact first.
3. Mark the old contact `verification_status = 'REPLACED'`, set `replaced_by_id`, set `admin_authorized = FALSE`, revoke active sessions/tokens bound to it, and record `CONTACT_REPLACED` in `owner_contact_audit_logs`.
4. If both owner contacts are lost simultaneously, require break-glass recovery via root SSH access to the Ubuntu server + offline director approval recorded in an external incident log.

## 6. Marketing Consent Suppression

`marketing_consent` defaults to `FALSE`. Campaign dispatch jobs must check `consents` / `suppressions` and MUST exclude owner contacts unless a separate, timestamped, documented `MARKETING_CONSENT_UPDATED` audit entry records explicit opt-in consent.

## 7. NestJS platform alignment (`platform/`)

The independent platform backend implements the same model through its own
protected configuration:

- Set `OWNER_PHONES` (comma-separated E.164) in `platform/.env` on the server
  only (mode 0600, never committed), then run
  `docker compose exec backend npm run prisma:seed`. Contacts are stored as
  SHA-256 hashes with status `PENDING_VERIFICATION` (only last-2 digits shown).
- Verification is completed explicitly by a Super Admin in
  Admin → Owner contacts → **Mark verified**, after the out-of-band checks in
  §3 above, and lands in the immutable platform audit log
  (`admin.owner_contact.verify`). Verification never grants roles by itself;
  the §4 gate still applies to any privileged-role assignment.
- The regression test in `GatewayCoreUnitTest`
  (`android client sources and resources do not embed protected owner phone numbers`)
  fails the build if a protected owner number reappears in `app/src/main/`.
