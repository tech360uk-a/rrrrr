-- ALO Gateway Server-Side Owner Contacts & Immutable Audit Schema
-- Safe to rerun (idempotent). Does NOT hardcode any real phone numbers.
-- Seed contacts strictly from protected server-side environment via bootstrap-owner-contacts.sh.

CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE IF NOT EXISTS owner_contacts (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    phone_e164          TEXT NOT NULL UNIQUE,
    phone_fingerprint   TEXT NOT NULL,
    label               TEXT NOT NULL DEFAULT 'Initial Owner Contact',
    verification_status TEXT NOT NULL DEFAULT 'PENDING_VERIFICATION'
        CHECK (verification_status IN ('PENDING_VERIFICATION', 'VERIFIED', 'DISABLED', 'REPLACED')),
    otp_hash            TEXT NULL,
    otp_expires_at      TIMESTAMPTZ NULL,
    otp_attempts        INTEGER NOT NULL DEFAULT 0 CHECK (otp_attempts >= 0),
    verified_at         TIMESTAMPTZ NULL,
    -- Admin privilege MUST NEVER be granted solely by phone number presence.
    admin_authorized    BOOLEAN NOT NULL DEFAULT FALSE,
    admin_authorized_at TIMESTAMPTZ NULL,
    admin_authorized_by TEXT NULL,
    -- Owner contacts are NOT blanket SMS marketing recipients.
    marketing_consent   BOOLEAN NOT NULL DEFAULT FALSE,
    consent_source      TEXT NULL,
    consent_recorded_at TIMESTAMPTZ NULL,
    is_bootstrap        BOOLEAN NOT NULL DEFAULT TRUE,
    replaced_by_id      UUID NULL REFERENCES owner_contacts(id),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_owner_phone_e164 CHECK (phone_e164 ~ '^\+[1-9][0-9]{7,14}$'),
    CONSTRAINT chk_verified_requires_timestamp CHECK (
        verification_status <> 'VERIFIED' OR verified_at IS NOT NULL
    ),
    CONSTRAINT chk_admin_requires_verified CHECK (
        admin_authorized = FALSE OR (verification_status = 'VERIFIED' AND admin_authorized_by IS NOT NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_owner_contacts_status
    ON owner_contacts(verification_status);

CREATE TABLE IF NOT EXISTS owner_contact_audit_logs (
    id               BIGSERIAL PRIMARY KEY,
    owner_contact_id UUID NULL REFERENCES owner_contacts(id),
    phone_fingerprint TEXT NOT NULL,
    action           TEXT NOT NULL CHECK (action IN (
        'BOOTSTRAP_SEEDED',
        'BOOTSTRAP_SKIPPED_EXISTS',
        'OTP_ISSUED',
        'OTP_VERIFY_FAILED',
        'OTP_VERIFIED',
        'MANUAL_VERIFICATION_RECORDED',
        'ADMIN_ROLE_AUTHORIZED',
        'CONTACT_DISABLED',
        'CONTACT_REPLACED',
        'MARKETING_CONSENT_UPDATED'
    )),
    actor            TEXT NOT NULL,
    detail           TEXT NOT NULL DEFAULT '',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_owner_contact_audit_contact
    ON owner_contact_audit_logs(owner_contact_id, created_at DESC);

-- Enforce immutability: block UPDATE and DELETE on owner_contact_audit_logs.
CREATE OR REPLACE FUNCTION prevent_owner_audit_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'owner_contact_audit_logs is append-only and immutable';
END;
$$;

DROP TRIGGER IF EXISTS trg_owner_audit_no_update ON owner_contact_audit_logs;
CREATE TRIGGER trg_owner_audit_no_update
    BEFORE UPDATE ON owner_contact_audit_logs
    FOR EACH ROW EXECUTE FUNCTION prevent_owner_audit_mutation();

DROP TRIGGER IF EXISTS trg_owner_audit_no_delete ON owner_contact_audit_logs;
CREATE TRIGGER trg_owner_audit_no_delete
    BEFORE DELETE ON owner_contact_audit_logs
    FOR EACH ROW EXECUTE FUNCTION prevent_owner_audit_mutation();
