import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { normalizeBdOrE164, phoneFingerprint, sha256Hex } from './security.mjs';

export function createStore({ filePath = null } = {}) {
  const state = {
    organizations: [],
    users: [],
    memberships: [],
    sessions: [],
    apiKeys: [],
    pairingSessions: [],
    devices: [],
    deviceCredentials: [],
    simSlots: [],
    messages: [],
    messageEvents: [],
    messageJobs: [],
    contacts: [],
    contactGroups: [],
    consents: [],
    suppressions: [],
    campaigns: [],
    campaignRecipients: [],
    webhooks: [],
    webhookDeliveries: [],
    usageRecords: [],
    ownerContacts: [],
    auditLogs: [],
    systemSettings: {
      superAdminClaimed: false,
      otpProviderMode: process.env.OTP_PROVIDER_MODE || 'unconfigured_manual_pending'
    }
  };

  if (filePath && fs.existsSync(filePath)) {
    const loaded = JSON.parse(fs.readFileSync(filePath, 'utf8'));
    Object.assign(state, loaded);
  }

  function persist() {
    if (!filePath) return;
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    const tmp = `${filePath}.${process.pid}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(state, null, 2), { mode: 0o600 });
    fs.renameSync(tmp, filePath);
  }

  function appendAudit({ organizationId = null, actor, action, detail = '' }) {
    const entry = Object.freeze({
      id: state.auditLogs.length + 1,
      organizationId,
      actor: String(actor || 'system'),
      action: String(action),
      detail: String(detail),
      createdAt: new Date().toISOString()
    });
    state.auditLogs.push(entry);
    persist();
    return entry;
  }

  function getAuditLogs({ organizationId = null, isSuperAdmin = false } = {}) {
    return state.auditLogs
      .filter((row) => isSuperAdmin || row.organizationId === organizationId)
      .map((row) => ({ ...row }));
  }

  function bootstrapOwnerContacts(rawEnvValue = process.env.OWNER_BOOTSTRAP_CONTACTS || '') {
    const result = { seeded: 0, skipped: 0, invalid: 0 };
    if (!rawEnvValue || !rawEnvValue.trim()) return result;
    const entries = rawEnvValue.split(',').map((s) => s.trim()).filter(Boolean);
    entries.forEach((raw, idx) => {
      const normalized = normalizeBdOrE164(raw);
      if (!normalized) {
        result.invalid += 1;
        return;
      }
      const fp = phoneFingerprint(normalized);
      const existing = state.ownerContacts.find((c) => c.phoneE164 === normalized);
      if (existing) {
        result.skipped += 1;
        appendAudit({
          actor: 'system-bootstrap',
          action: 'BOOTSTRAP_SKIPPED_EXISTS',
          detail: `fingerprint=${fp}; existing record preserved untouched`
        });
        return;
      }
      state.ownerContacts.push({
        id: crypto.randomUUID(),
        phoneE164: normalized,
        phoneFingerprint: fp,
        label: `Initial Owner Contact ${idx + 1}`,
        verificationStatus: 'PENDING_VERIFICATION',
        otpHash: null,
        otpExpiresAt: null,
        otpAttempts: 0,
        verifiedAt: null,
        adminAuthorized: false,
        adminAuthorizedBy: null,
        adminAuthorizedAt: null,
        marketingConsent: false,
        isBootstrap: true,
        replacedById: null,
        createdAt: new Date().toISOString()
      });
      result.seeded += 1;
      appendAudit({
        actor: 'system-bootstrap',
        action: 'BOOTSTRAP_SEEDED',
        detail: `fingerprint=${fp}; status=PENDING_VERIFICATION; adminAuthorized=false; marketingConsent=false`
      });
    });
    persist();
    return result;
  }

  function isSuppressed(organizationId, phoneE164) {
    return state.suppressions.some(
      (s) => s.organizationId === organizationId && s.phoneE164 === phoneE164
    );
  }

  function hasExplicitConsent(organizationId, phoneE164) {
    const matching = state.consents.filter(
      (c) => c.organizationId === organizationId && c.phoneE164 === phoneE164
    );
    if (matching.length === 0) return false;
    return matching[matching.length - 1].status === 'OPTED_IN';
  }

  function claimNextJob(deviceId, organizationId) {
    const now = Date.now();
    const dueJob = state.messageJobs.find((job) => {
      if (job.organizationId !== organizationId) return false;
      if (job.state !== 'QUEUED' && job.state !== 'RETRY_QUEUED') return false;
      if (job.deviceId && job.deviceId !== deviceId) return false;
      return new Date(job.nextAttemptAt).getTime() <= now;
    });
    if (!dueJob) return null;
    // Synchronous single-threaded transition ensures atomic claim in-process.
    dueJob.state = 'ASSIGNED';
    dueJob.deviceId = deviceId;
    dueJob.attempts += 1;
    dueJob.lockedAt = new Date().toISOString();
    const msg = state.messages.find((m) => m.id === dueJob.messageId);
    if (msg) {
      msg.status = 'ASSIGNED';
      msg.deviceId = deviceId;
      msg.updatedAt = new Date().toISOString();
      state.messageEvents.push({
        id: state.messageEvents.length + 1,
        messageId: msg.id,
        status: 'ASSIGNED',
        detail: `Assigned to device ${deviceId} (attempt ${dueJob.attempts})`,
        occurredAt: msg.updatedAt
      });
    }
    persist();
    return { job: { ...dueJob }, message: msg ? { ...msg } : null };
  }

  function recordMessageEvent(messageId, status, detail = '') {
    const msg = state.messages.find((m) => m.id === messageId);
    if (!msg) return null;
    msg.status = status;
    msg.updatedAt = new Date().toISOString();
    state.messageEvents.push({
      id: state.messageEvents.length + 1,
      messageId,
      status,
      detail,
      occurredAt: msg.updatedAt
    });
    persist();
    return msg;
  }

  function sanitizeApiKey(record) {
    return {
      id: record.id,
      organizationId: record.organizationId,
      label: record.label,
      keyPrefix: record.keyPrefix,
      scopes: [...record.scopes],
      rateLimitPerMin: record.rateLimitPerMin,
      expiresAt: record.expiresAt,
      revokedAt: record.revokedAt,
      lastUsedAt: record.lastUsedAt,
      usageCount: record.usageCount,
      createdAt: record.createdAt
    };
  }

  function sanitizeOwnerContact(record) {
    return {
      id: record.id,
      label: record.label,
      phoneFingerprint: record.phoneFingerprint,
      maskedPhone: `****${record.phoneE164.slice(-4)}`,
      verificationStatus: record.verificationStatus,
      verifiedAt: record.verifiedAt,
      adminAuthorized: record.adminAuthorized,
      adminAuthorizedBy: record.adminAuthorizedBy,
      marketingConsent: record.marketingConsent,
      isBootstrap: record.isBootstrap,
      createdAt: record.createdAt
    };
  }

  function verifyApiKey(rawKey) {
    const hash = sha256Hex(rawKey);
    const key = state.apiKeys.find((k) => k.keyHash === hash);
    if (!key) return null;
    if (key.revokedAt) return null;
    if (key.expiresAt && new Date(key.expiresAt).getTime() <= Date.now()) return null;
    key.lastUsedAt = new Date().toISOString();
    key.usageCount += 1;
    persist();
    return key;
  }

  function verifyDeviceToken(rawToken) {
    const hash = sha256Hex(rawToken);
    const cred = state.deviceCredentials.find((c) => c.tokenHash === hash);
    if (!cred || cred.revokedAt) return null;
    const device = state.devices.find((d) => d.id === cred.deviceId);
    if (!device || device.status === 'REVOKED' || device.revokedAt) return null;
    return { cred, device };
  }

  return {
    state,
    persist,
    appendAudit,
    getAuditLogs,
    bootstrapOwnerContacts,
    isSuppressed,
    hasExplicitConsent,
    claimNextJob,
    recordMessageEvent,
    sanitizeApiKey,
    sanitizeOwnerContact,
    verifyApiKey,
    verifyDeviceToken
  };
}
