import crypto from 'node:crypto';
import http from 'node:http';
import { pathToFileURL } from 'node:url';
import { renderDashboardHtml } from './dashboard-html.mjs';
import {
  generateToken,
  hashPassword,
  normalizeBdOrE164,
  sha256Hex,
  signWebhookPayload,
  timingSafeEqualStr,
  validateWebhookTargetUrl,
  verifyPassword
} from './security.mjs';
import { createStore } from './store.mjs';

const MAX_BODY_BYTES = 128 * 1024;
const ALLOWED_SCOPES = new Set([
  'messages:send',
  'messages:read',
  'devices:read',
  'devices:manage',
  'contacts:manage',
  'campaigns:manage',
  'webhooks:manage',
  'usage:read'
]);

const VALID_JOB_STATUSES = new Set([
  'SENDING', 'SENT', 'DELIVERED', 'DELIVERY_UNKNOWN', 'FAILED', 'RETRY_QUEUED', 'PERMANENTLY_FAILED'
]);

function setSecurityHeaders(res) {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('Content-Security-Policy', "default-src 'self'; style-src 'unsafe-inline'; frame-ancestors 'none'");
}

function sendJson(res, status, payload) {
  setSecurityHeaders(res);
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.end(JSON.stringify(payload));
}

function sendHtml(res, status, html) {
  setSecurityHeaders(res);
  res.statusCode = status;
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.end(html);
}

async function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error('Payload too large'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (chunks.length === 0) return resolve({});
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch {
        reject(Object.assign(new Error('Invalid JSON payload'), { statusCode: 400 }));
      }
    });
    req.on('error', reject);
  });
}

function extractBearer(req) {
  const auth = req.headers.authorization || '';
  if (!auth.startsWith('Bearer ')) return null;
  const token = auth.slice(7).trim();
  return token || null;
}

export function createPlatformServer({
  store = createStore({ filePath: process.env.STORE_FILE_PATH || null }),
  otpDeliveryAdapter = null,
  ownerBootstrapEnv = process.env.OWNER_BOOTSTRAP_CONTACTS || '',
  superAdminPasscode = process.env.SUPER_ADMIN_BOOTSTRAP_PASSCODE || ''
} = {}) {
  store.bootstrapOwnerContacts(ownerBootstrapEnv);

  function authSession(req) {
    const token = extractBearer(req);
    if (!token) return null;
    const hash = sha256Hex(token);
    const session = store.state.sessions.find((s) => s.accessTokenHash === hash && !s.revokedAt);
    if (!session || new Date(session.expiresAt).getTime() <= Date.now()) return null;
    const user = store.state.users.find((u) => u.id === session.userId && u.status === 'ACTIVE');
    if (!user) return null;
    const membership = store.state.memberships.find(
      (m) => m.userId === user.id && m.organizationId === session.organizationId
    );
    if (!membership) return null;
    return { user, session, membership, orgId: membership.organizationId, role: membership.roleCode };
  }

  function authApiKey(req, requiredScope) {
    const token = extractBearer(req);
    if (!token) return null;
    const key = store.verifyApiKey(token);
    if (!key) return null;
    if (requiredScope && !key.scopes.includes(requiredScope)) return { forbidden: true, key };
    return { key, orgId: key.organizationId };
  }

  function authDevice(req) {
    const token = extractBearer(req);
    if (!token) return null;
    return store.verifyDeviceToken(token);
  }

  function authCustomerOrApiKey(req, requiredScope) {
    const sess = authSession(req);
    if (sess) return { mode: 'session', orgId: sess.orgId, actor: sess.user.email, role: sess.role };
    const api = authApiKey(req, requiredScope);
    if (api?.forbidden) return { forbidden: true };
    if (api) return { mode: 'apikey', orgId: api.orgId, actor: `apikey:${api.key.keyPrefix}`, role: 'API_KEY' };
    return null;
  }

  function enqueueOutboundMessage({ orgId, toE164, body, deviceId = null, idempotencyKey = null, actor }) {
    const fingerprint = sha256Hex(`${orgId}|${toE164}|${body}|${deviceId || ''}`);
    if (idempotencyKey) {
      const existing = store.state.messages.find(
        (m) => m.organizationId === orgId && m.idempotencyKey === idempotencyKey
      );
      if (existing) {
        if (existing.payloadFingerprint !== fingerprint) {
          return { conflict: true, message: existing };
        }
        return { duplicate: true, message: existing };
      }
    }
    const now = new Date().toISOString();
    const message = {
      id: crypto.randomUUID(),
      organizationId: orgId,
      direction: 'OUTBOUND',
      recipientE164: toE164,
      body,
      status: 'QUEUED',
      idempotencyKey,
      payloadFingerprint: fingerprint,
      deviceId,
      errorReason: null,
      createdAt: now,
      updatedAt: now
    };
    const job = {
      id: crypto.randomUUID(),
      messageId: message.id,
      organizationId: orgId,
      deviceId,
      state: 'QUEUED',
      attempts: 0,
      maxAttempts: 3,
      nextAttemptAt: now,
      lockedAt: null,
      createdAt: now
    };
    store.state.messages.push(message);
    store.state.messageJobs.push(job);
    store.state.messageEvents.push({
      id: store.state.messageEvents.length + 1,
      messageId: message.id,
      status: 'ACCEPTED',
      detail: `Accepted by Cloud API (${actor})`,
      occurredAt: now
    });
    store.state.usageRecords.push({
      organizationId: orgId,
      metric: 'sms_accepted',
      quantity: 1,
      recordedAt: now
    });
    store.persist();
    return { message, job };
  }

  function recordWebhookDeliveries(orgId, eventType, payloadObj) {
    const timestampSec = Math.floor(Date.now() / 1000);
    const rawBody = JSON.stringify(payloadObj);
    const hooks = store.state.webhooks.filter(
      (w) => w.organizationId === orgId && w.isEnabled && w.events.includes(eventType)
    );
    const deliveries = hooks.map((w) => {
      const signature = signWebhookPayload(w.signingSecret, timestampSec, rawBody);
      const delivery = {
        id: store.state.webhookDeliveries.length + 1,
        webhookId: w.id,
        organizationId: orgId,
        eventType,
        targetUrl: w.url,
        timestampSec,
        signature,
        status: 'QUEUED_FOR_DISPATCH',
        attemptedAt: new Date().toISOString()
      };
      store.state.webhookDeliveries.push(delivery);
      return delivery;
    });
    if (deliveries.length > 0) store.persist();
    return deliveries;
  }

  const server = http.createServer(async (req, res) => {
    try {
      const parsedUrl = new URL(req.url || '/', 'http://localhost');
      const path = parsedUrl.pathname;
      const method = req.method || 'GET';

      // --- Health & Dashboards ---
      if (method === 'GET' && (path === '/health' || path === '/api/v1/health')) {
        return sendJson(res, 200, {
          ok: true,
          service: 'alo-gateway-platform',
          status: 'healthy',
          timestamp: new Date().toISOString(),
          otpProviderMode: store.state.systemSettings.otpProviderMode
        });
      }
      if (method === 'GET' && (path === '/' || path === '/dashboard')) {
        return sendHtml(res, 200, renderDashboardHtml({ title: 'ALO Gateway Dashboard', mode: 'customer' }));
      }
      if (method === 'GET' && path === '/admin') {
        return sendHtml(res, 200, renderDashboardHtml({ title: 'ALO Gateway Super Admin', mode: 'admin' }));
      }

      // --- Official APK Release Metadata (rejects debug APKs) ---
      if (method === 'GET' && path === '/api/v1/releases/latest') {
        const verified = process.env.APK_LATEST_SIGNING_VERIFIED === 'true';
        const url = process.env.APK_LATEST_DOWNLOAD_URL || '';
        const sha = process.env.APK_LATEST_SHA256 || '';
        if (!verified || !url || !sha || /debug/i.test(url)) {
          return sendJson(res, 503, {
            ok: false,
            status: 'BLOCKED',
            error: 'No production-signed release APK has been published yet. Debug APKs are blocked from production release.'
          });
        }
        return sendJson(res, 200, {
          ok: true,
          version: process.env.APK_LATEST_VERSION,
          versionCode: Number(process.env.APK_LATEST_VERSION_CODE || 1),
          minSdk: Number(process.env.APK_LATEST_MIN_SDK || 24),
          sha256: sha,
          downloadUrl: url,
          signingVerified: true
        });
      }

      // --- Customer Registration & Auth ---
      if (method === 'POST' && path === '/api/v1/auth/register') {
        const body = await readJsonBody(req);
        const email = String(body.email || '').trim().toLowerCase();
        const password = String(body.password || '');
        const orgName = String(body.organizationName || '').trim();
        const fullName = String(body.fullName || '').trim();
        if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) return sendJson(res, 400, { error: 'Valid email required' });
        if (password.length < 10) return sendJson(res, 400, { error: 'Password must be at least 10 characters' });
        if (!orgName) return sendJson(res, 400, { error: 'Organization name required' });
        if (store.state.users.some((u) => u.email === email)) {
          return sendJson(res, 409, { error: 'Email already registered' });
        }
        const org = {
          id: crypto.randomUUID(),
          name: orgName,
          slug: `${orgName.toLowerCase().replace(/[^a-z0-9]+/g, '-')}-${crypto.randomBytes(3).toString('hex')}`,
          accountType: body.accountType === 'SAAS' ? 'SAAS' : 'PRIVATE',
          status: 'ACTIVE',
          createdAt: new Date().toISOString()
        };
        const user = {
          id: crypto.randomUUID(),
          email,
          fullName: fullName || email,
          passwordHash: hashPassword(password),
          emailVerified: false,
          status: 'ACTIVE',
          createdAt: new Date().toISOString()
        };
        store.state.organizations.push(org);
        store.state.users.push(user);
        store.state.memberships.push({
          id: crypto.randomUUID(),
          organizationId: org.id,
          userId: user.id,
          roleCode: 'OWNER',
          createdAt: new Date().toISOString()
        });
        store.appendAudit({ organizationId: org.id, actor: email, action: 'CUSTOMER_REGISTERED', detail: `org=${org.id}` });
        return sendJson(res, 201, {
          ok: true,
          user: { id: user.id, email: user.email, fullName: user.fullName, emailVerified: user.emailVerified },
          organization: org
        });
      }

      if (method === 'POST' && path === '/api/v1/auth/login') {
        const body = await readJsonBody(req);
        const email = String(body.email || '').trim().toLowerCase();
        const password = String(body.password || '');
        const user = store.state.users.find((u) => u.email === email && u.status === 'ACTIVE');
        if (!user || !verifyPassword(password, user.passwordHash)) {
          return sendJson(res, 401, { error: 'Invalid email or password' });
        }
        const membership = store.state.memberships.find((m) => m.userId === user.id);
        const accessToken = generateToken('alo_sess', 24);
        const refreshToken = generateToken('alo_ref', 24);
        const session = {
          id: crypto.randomUUID(),
          userId: user.id,
          organizationId: membership.organizationId,
          accessTokenHash: sha256Hex(accessToken),
          refreshTokenHash: sha256Hex(refreshToken),
          expiresAt: new Date(Date.now() + 3600_000).toISOString(),
          revokedAt: null,
          createdAt: new Date().toISOString()
        };
        store.state.sessions.push(session);
        store.persist();
        return sendJson(res, 200, {
          ok: true,
          accessToken,
          refreshToken,
          expiresIn: 3600,
          organizationId: membership.organizationId,
          role: membership.roleCode
        });
      }

      if (method === 'POST' && path === '/api/v1/auth/refresh') {
        const body = await readJsonBody(req);
        const refreshToken = String(body.refreshToken || '');
        const hash = sha256Hex(refreshToken);
        const oldSession = store.state.sessions.find((s) => s.refreshTokenHash === hash && !s.revokedAt);
        if (!oldSession) return sendJson(res, 401, { error: 'Invalid or revoked refresh token' });
        oldSession.revokedAt = new Date().toISOString();
        const newAccess = generateToken('alo_sess', 24);
        const newRefresh = generateToken('alo_ref', 24);
        store.state.sessions.push({
          id: crypto.randomUUID(),
          userId: oldSession.userId,
          organizationId: oldSession.organizationId,
          accessTokenHash: sha256Hex(newAccess),
          refreshTokenHash: sha256Hex(newRefresh),
          expiresAt: new Date(Date.now() + 3600_000).toISOString(),
          revokedAt: null,
          createdAt: new Date().toISOString()
        });
        store.persist();
        return sendJson(res, 200, { ok: true, accessToken: newAccess, refreshToken: newRefresh, expiresIn: 3600 });
      }

      // --- Cloud API Key Management (server-generated, SHA-256 hashed) ---
      if (method === 'POST' && path === '/api/v1/api-keys') {
        const sess = authSession(req);
        if (!sess) return sendJson(res, 401, { error: 'Authentication required' });
        const body = await readJsonBody(req);
        const label = String(body.label || 'Default Cloud Key').trim();
        const scopes = Array.isArray(body.scopes) && body.scopes.length > 0
          ? body.scopes.filter((s) => ALLOWED_SCOPES.has(s))
          : ['messages:send', 'messages:read'];
        if (scopes.length === 0) return sendJson(res, 400, { error: 'At least one valid scope required' });
        const rawKey = generateToken('alo_live', 24);
        const record = {
          id: crypto.randomUUID(),
          organizationId: sess.orgId,
          label,
          keyPrefix: rawKey.slice(0, 14),
          keyHash: sha256Hex(rawKey),
          scopes,
          rateLimitPerMin: Number(body.rateLimitPerMin || 60),
          expiresAt: body.expiresAt || null,
          revokedAt: null,
          lastUsedAt: null,
          usageCount: 0,
          createdBy: sess.user.id,
          createdAt: new Date().toISOString()
        };
        store.state.apiKeys.push(record);
        store.appendAudit({
          organizationId: sess.orgId,
          actor: sess.user.email,
          action: 'API_KEY_CREATED',
          detail: `id=${record.id}; prefix=${record.keyPrefix}; scopes=${scopes.join(',')}`
        });
        return sendJson(res, 201, { ok: true, apiKey: rawKey, metadata: store.sanitizeApiKey(record) });
      }

      if (method === 'GET' && path === '/api/v1/api-keys') {
        const sess = authSession(req);
        if (!sess) return sendJson(res, 401, { error: 'Authentication required' });
        const keys = store.state.apiKeys
          .filter((k) => k.organizationId === sess.orgId)
          .map(store.sanitizeApiKey);
        return sendJson(res, 200, { ok: true, apiKeys: keys });
      }

      const revokeKeyMatch = path.match(/^\/api\/v1\/api-keys\/([^/]+)$/);
      if (method === 'DELETE' && revokeKeyMatch) {
        const sess = authSession(req);
        if (!sess) return sendJson(res, 401, { error: 'Authentication required' });
        const record = store.state.apiKeys.find(
          (k) => k.id === revokeKeyMatch[1] && k.organizationId === sess.orgId
        );
        if (!record) return sendJson(res, 404, { error: 'API key not found' });
        record.revokedAt = new Date().toISOString();
        store.appendAudit({
          organizationId: sess.orgId,
          actor: sess.user.email,
          action: 'API_KEY_REVOKED',
          detail: `id=${record.id}; prefix=${record.keyPrefix}`
        });
        return sendJson(res, 200, { ok: true, metadata: store.sanitizeApiKey(record) });
      }

      // --- QR Pairing Sessions (short-lived, single-use, replay-protected) ---
      if (method === 'POST' && path === '/api/v1/pairing-sessions') {
        const sess = authSession(req);
        if (!sess) return sendJson(res, 401, { error: 'Authentication required' });
        const pairingToken = generateToken('alo_pair', 18);
        const expiresAt = new Date(Date.now() + 5 * 60_000).toISOString();
        const session = {
          id: crypto.randomUUID(),
          organizationId: sess.orgId,
          tokenHash: sha256Hex(pairingToken),
          createdBy: sess.user.id,
          expiresAt,
          consumedAt: null,
          deviceId: null,
          createdAt: new Date().toISOString()
        };
        store.state.pairingSessions.push(session);
        store.appendAudit({
          organizationId: sess.orgId,
          actor: sess.user.email,
          action: 'PAIRING_SESSION_CREATED',
          detail: `id=${session.id}; expiresAt=${expiresAt}`
        });
        return sendJson(res, 201, {
          ok: true,
          pairingSessionId: session.id,
          pairingToken,
          expiresAt,
          qrUri: `alo://enroll?token=${encodeURIComponent(pairingToken)}`
        });
      }

      if (method === 'POST' && path === '/api/v1/pairing-sessions/claim') {
        const body = await readJsonBody(req);
        const pairingToken = String(body.pairingToken || '');
        const hash = sha256Hex(pairingToken);
        const pairing = store.state.pairingSessions.find((p) => p.tokenHash === hash);
        if (!pairing) return sendJson(res, 404, { error: 'Invalid pairing token' });
        if (pairing.consumedAt) return sendJson(res, 409, { error: 'Pairing token already used (replay rejected)' });
        if (new Date(pairing.expiresAt).getTime() <= Date.now()) {
          return sendJson(res, 410, { error: 'Pairing token expired' });
        }
        pairing.consumedAt = new Date().toISOString();
        const device = {
          id: crypto.randomUUID(),
          organizationId: pairing.organizationId,
          name: String(body.deviceName || 'Android SIM Gateway').trim(),
          status: 'ONLINE',
          appVersion: String(body.appVersion || '1.0'),
          batteryPercent: null,
          networkType: null,
          lastSeenAt: new Date().toISOString(),
          revokedAt: null,
          createdAt: new Date().toISOString()
        };
        const rawDeviceToken = generateToken('alo_dev', 24);
        store.state.devices.push(device);
        store.state.deviceCredentials.push({
          id: crypto.randomUUID(),
          deviceId: device.id,
          tokenHash: sha256Hex(rawDeviceToken),
          tokenPrefix: rawDeviceToken.slice(0, 14),
          revokedAt: null,
          createdAt: new Date().toISOString()
        });
        pairing.deviceId = device.id;
        store.appendAudit({
          organizationId: pairing.organizationId,
          actor: `device:${device.id}`,
          action: 'DEVICE_PAIRED',
          detail: `pairingSession=${pairing.id}; deviceName=${device.name}`
        });
        return sendJson(res, 201, { ok: true, device, deviceToken: rawDeviceToken });
      }

      // --- Device Management, Heartbeats & Revocation ---
      if (method === 'GET' && path === '/api/v1/devices') {
        const auth = authCustomerOrApiKey(req, 'devices:read');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const devices = store.state.devices.filter((d) => d.organizationId === auth.orgId);
        return sendJson(res, 200, { ok: true, devices });
      }

      if (method === 'POST' && path === '/api/v1/devices/heartbeat') {
        const dev = authDevice(req);
        if (!dev) return sendJson(res, 401, { error: 'Invalid or revoked device credential' });
        const body = await readJsonBody(req);
        dev.device.status = 'ONLINE';
        dev.device.lastSeenAt = new Date().toISOString();
        if (typeof body.batteryPercent === 'number') dev.device.batteryPercent = body.batteryPercent;
        if (body.networkType) dev.device.networkType = String(body.networkType);
        store.persist();
        return sendJson(res, 200, { ok: true, deviceId: dev.device.id, status: dev.device.status });
      }

      const revokeDeviceMatch = path.match(/^\/api\/v1\/devices\/([^/]+)\/revoke$/);
      if (method === 'POST' && revokeDeviceMatch) {
        const sess = authSession(req);
        if (!sess) return sendJson(res, 401, { error: 'Authentication required' });
        const device = store.state.devices.find(
          (d) => d.id === revokeDeviceMatch[1] && d.organizationId === sess.orgId
        );
        if (!device) return sendJson(res, 404, { error: 'Device not found' });
        const now = new Date().toISOString();
        device.status = 'REVOKED';
        device.revokedAt = now;
        store.state.deviceCredentials
          .filter((c) => c.deviceId === device.id)
          .forEach((c) => { c.revokedAt = now; });
        store.appendAudit({
          organizationId: sess.orgId,
          actor: sess.user.email,
          action: 'DEVICE_REVOKED',
          detail: `deviceId=${device.id}`
        });
        return sendJson(res, 200, { ok: true, device });
      }

      // --- SMS Engine (Send, Atomic Claim, Status Sync, Inbound STOP/START/HELP) ---
      if (method === 'POST' && path === '/api/v1/messages/send') {
        const auth = authCustomerOrApiKey(req, 'messages:send');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const body = await readJsonBody(req);
        const toE164 = normalizeBdOrE164(body.to);
        const text = String(body.message || '').trim();
        if (!toE164) return sendJson(res, 400, { error: 'Valid Bangladesh or E.164 recipient required' });
        if (!text) return sendJson(res, 400, { error: 'Message body is required' });
        if (store.isSuppressed(auth.orgId, toE164)) {
          return sendJson(res, 422, { error: 'Recipient is suppressed (opt-out enforced)' });
        }
        const idempotencyKey = (req.headers['idempotency-key'] || body.idempotencyKey || null);
        const outcome = enqueueOutboundMessage({
          orgId: auth.orgId,
          toE164,
          body: text,
          deviceId: body.deviceId || null,
          idempotencyKey: idempotencyKey ? String(idempotencyKey) : null,
          actor: auth.actor
        });
        if (outcome.conflict) {
          return sendJson(res, 409, { error: 'Idempotency-Key reused with different payload' });
        }
        return sendJson(res, outcome.duplicate ? 200 : 202, {
          ok: true,
          duplicate: Boolean(outcome.duplicate),
          messageId: outcome.message.id,
          status: outcome.message.status
        });
      }

      if (method === 'GET' && path === '/api/v1/messages') {
        const auth = authCustomerOrApiKey(req, 'messages:read');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const messages = store.state.messages.filter((m) => m.organizationId === auth.orgId);
        return sendJson(res, 200, { ok: true, messages });
      }

      if (method === 'POST' && path === '/api/v1/jobs/claim') {
        const dev = authDevice(req);
        if (!dev) return sendJson(res, 401, { error: 'Invalid or revoked device credential' });
        const claimed = store.claimNextJob(dev.device.id, dev.device.organizationId);
        if (!claimed) return sendJson(res, 200, { ok: true, job: null });
        return sendJson(res, 200, { ok: true, job: claimed.job, message: claimed.message });
      }

      const jobStatusMatch = path.match(/^\/api\/v1\/jobs\/([^/]+)\/status$/);
      if (method === 'POST' && jobStatusMatch) {
        const dev = authDevice(req);
        if (!dev) return sendJson(res, 401, { error: 'Invalid or revoked device credential' });
        const body = await readJsonBody(req);
        const status = String(body.status || '');
        if (!VALID_JOB_STATUSES.has(status)) return sendJson(res, 400, { error: 'Invalid status value' });
        const job = store.state.messageJobs.find(
          (j) => j.id === jobStatusMatch[1] && j.organizationId === dev.device.organizationId && j.deviceId === dev.device.id
        );
        if (!job) return sendJson(res, 404, { error: 'Job not found for this device' });
        job.state = (status === 'SENT' || status === 'DELIVERED' || status === 'DELIVERY_UNKNOWN') ? 'DONE' : status;
        const msg = store.recordMessageEvent(job.messageId, status, String(body.detail || ''));
        const deliveries = recordWebhookDeliveries(dev.device.organizationId, `message.${status.toLowerCase()}`, {
          messageId: msg?.id,
          status,
          deviceId: dev.device.id
        });
        return sendJson(res, 200, { ok: true, status, webhooksQueued: deliveries.length });
      }

      if (method === 'POST' && path === '/api/v1/inbound') {
        const dev = authDevice(req);
        if (!dev) return sendJson(res, 401, { error: 'Invalid or revoked device credential' });
        const body = await readJsonBody(req);
        const fromE164 = normalizeBdOrE164(body.from);
        const text = String(body.message || '').trim();
        if (!fromE164 || !text) return sendJson(res, 400, { error: 'Valid sender and message required' });
        const orgId = dev.device.organizationId;
        const now = new Date().toISOString();
        const msg = {
          id: crypto.randomUUID(),
          organizationId: orgId,
          direction: 'INBOUND',
          recipientE164: fromE164,
          body: text,
          status: 'RECEIVED',
          deviceId: dev.device.id,
          createdAt: now,
          updatedAt: now
        };
        store.state.messages.push(msg);
        const keyword = text.toUpperCase();
        if (keyword === 'STOP' || keyword === 'UNSUBSCRIBE') {
          if (!store.isSuppressed(orgId, fromE164)) {
            store.state.suppressions.push({
              id: crypto.randomUUID(),
              organizationId: orgId,
              phoneE164: fromE164,
              reason: `INBOUND_${keyword}`,
              source: `device:${dev.device.id}`,
              createdAt: now
            });
          }
          store.state.consents.push({
            id: crypto.randomUUID(), organizationId: orgId, phoneE164: fromE164, status: 'OPTED_OUT', source: keyword, recordedAt: now
          });
        } else if (keyword === 'START') {
          store.state.suppressions = store.state.suppressions.filter(
            (s) => !(s.organizationId === orgId && s.phoneE164 === fromE164)
          );
          store.state.consents.push({
            id: crypto.randomUUID(), organizationId: orgId, phoneE164: fromE164, status: 'OPTED_IN', source: 'START', recordedAt: now
          });
        }
        store.persist();
        recordWebhookDeliveries(orgId, 'message.inbound', { messageId: msg.id, from: fromE164, body: text });
        return sendJson(res, 201, { ok: true, messageId: msg.id, keywordHandled: ['STOP', 'UNSUBSCRIBE', 'START', 'HELP'].includes(keyword) });
      }

      // --- Contacts, Consents & Campaigns ---
      if (method === 'POST' && path === '/api/v1/contacts') {
        const auth = authCustomerOrApiKey(req, 'contacts:manage');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const body = await readJsonBody(req);
        const phoneE164 = normalizeBdOrE164(body.phone);
        if (!phoneE164) return sendJson(res, 400, { error: 'Valid phone number required' });
        const contact = {
          id: crypto.randomUUID(),
          organizationId: auth.orgId,
          phoneE164,
          fullName: String(body.fullName || '').trim(),
          createdAt: new Date().toISOString()
        };
        store.state.contacts.push(contact);
        if (body.marketingConsent === true && body.consentSource) {
          store.state.consents.push({
            id: crypto.randomUUID(),
            organizationId: auth.orgId,
            phoneE164,
            status: 'OPTED_IN',
            source: String(body.consentSource),
            recordedAt: new Date().toISOString()
          });
        }
        store.persist();
        return sendJson(res, 201, { ok: true, contact });
      }

      if (method === 'POST' && path === '/api/v1/campaigns') {
        const auth = authCustomerOrApiKey(req, 'campaigns:manage');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const body = await readJsonBody(req);
        const name = String(body.name || '').trim();
        const text = String(body.message || '').trim();
        const recipients = Array.isArray(body.recipients) ? body.recipients : [];
        if (!name || !text || recipients.length === 0) {
          return sendJson(res, 400, { error: 'Campaign name, message, and recipients are required' });
        }
        const campaign = {
          id: crypto.randomUUID(),
          organizationId: auth.orgId,
          name,
          body: text,
          status: 'COMPLETED',
          enqueued: 0,
          skippedSuppressed: 0,
          skippedNoConsent: 0,
          createdAt: new Date().toISOString()
        };
        recipients.forEach((raw) => {
          const phone = normalizeBdOrE164(raw);
          if (!phone) return;
          if (store.isSuppressed(auth.orgId, phone)) {
            campaign.skippedSuppressed += 1;
            return;
          }
          if (!store.hasExplicitConsent(auth.orgId, phone)) {
            campaign.skippedNoConsent += 1;
            return;
          }
          enqueueOutboundMessage({
            orgId: auth.orgId, toE164: phone, body: text, actor: `campaign:${campaign.id}`
          });
          campaign.enqueued += 1;
        });
        store.state.campaigns.push(campaign);
        store.appendAudit({
          organizationId: auth.orgId,
          actor: auth.actor,
          action: 'CAMPAIGN_DISPATCHED',
          detail: `id=${campaign.id}; enqueued=${campaign.enqueued}; suppressed=${campaign.skippedSuppressed}; noConsent=${campaign.skippedNoConsent}`
        });
        return sendJson(res, 201, { ok: true, campaign });
      }

      // --- Webhooks (HTTPS + SSRF protection + HMAC-SHA256 signing) ---
      if (method === 'POST' && path === '/api/v1/webhooks') {
        const auth = authCustomerOrApiKey(req, 'webhooks:manage');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const body = await readJsonBody(req);
        const check = validateWebhookTargetUrl(body.url);
        if (!check.ok) return sendJson(res, 400, { error: check.reason });
        const signingSecret = generateToken('alo_whsec', 24);
        const webhook = {
          id: crypto.randomUUID(),
          organizationId: auth.orgId,
          url: check.url,
          signingSecret,
          events: Array.isArray(body.events) && body.events.length > 0
            ? body.events
            : ['message.sent', 'message.delivered', 'message.failed', 'message.inbound'],
          isEnabled: true,
          createdAt: new Date().toISOString()
        };
        store.state.webhooks.push(webhook);
        store.persist();
        return sendJson(res, 201, {
          ok: true,
          webhook: { id: webhook.id, url: webhook.url, events: webhook.events, signingSecret }
        });
      }

      if (method === 'GET' && path === '/api/v1/analytics') {
        const auth = authCustomerOrApiKey(req, 'usage:read');
        if (!auth) return sendJson(res, 401, { error: 'Authentication required' });
        if (auth.forbidden) return sendJson(res, 403, { error: 'Insufficient API key scope' });
        const messages = store.state.messages.filter((m) => m.organizationId === auth.orgId);
        return sendJson(res, 200, {
          ok: true,
          totals: {
            messages: messages.length,
            queued: messages.filter((m) => m.status === 'QUEUED').length,
            sent: messages.filter((m) => m.status === 'SENT').length,
            delivered: messages.filter((m) => m.status === 'DELIVERED').length,
            failed: messages.filter((m) => m.status === 'FAILED').length,
            inbound: messages.filter((m) => m.direction === 'INBOUND').length,
            suppressions: store.state.suppressions.filter((s) => s.organizationId === auth.orgId).length,
            devicesOnline: store.state.devices.filter((d) => d.organizationId === auth.orgId && d.status === 'ONLINE').length
          }
        });
      }

      // --- Protected Super Admin: Owner Contacts, OTP Verification & Audit Logs ---
      if (method === 'POST' && path === '/api/v1/admin/bootstrap-claim') {
        const sess = authSession(req);
        if (!sess) return sendJson(res, 401, { error: 'Authentication required' });
        const body = await readJsonBody(req);
        if (superAdminPasscode) {
          if (!timingSafeEqualStr(String(body.passcode || ''), superAdminPasscode)) {
            return sendJson(res, 403, { error: 'Invalid Super Admin bootstrap passcode' });
          }
        } else if (store.state.systemSettings.superAdminClaimed) {
          return sendJson(res, 409, { error: 'Super Admin already claimed' });
        }
        sess.membership.roleCode = 'SUPER_ADMIN';
        store.state.systemSettings.superAdminClaimed = true;
        store.appendAudit({
          actor: sess.user.email,
          action: 'SUPER_ADMIN_CLAIMED',
          detail: `userId=${sess.user.id}`
        });
        return sendJson(res, 200, { ok: true, role: 'SUPER_ADMIN' });
      }

      if (path.startsWith('/api/v1/admin/')) {
        const sess = authSession(req);
        if (!sess || sess.role !== 'SUPER_ADMIN') {
          return sendJson(res, 403, { error: 'Super Admin authorization required' });
        }

        if (method === 'GET' && path === '/api/v1/admin/owner-contacts') {
          return sendJson(res, 200, {
            ok: true,
            ownerContacts: store.state.ownerContacts.map(store.sanitizeOwnerContact),
            otpProviderMode: store.state.systemSettings.otpProviderMode
          });
        }

        const issueOtpMatch = path.match(/^\/api\/v1\/admin\/owner-contacts\/([^/]+)\/otp\/issue$/);
        if (method === 'POST' && issueOtpMatch) {
          if (!otpDeliveryAdapter) {
            return sendJson(res, 503, {
              ok: false,
              status: 'BLOCKED',
              error: 'OTP delivery provider is not configured. Use documented manual verification procedure.'
            });
          }
          const contact = store.state.ownerContacts.find((c) => c.id === issueOtpMatch[1]);
          if (!contact) return sendJson(res, 404, { error: 'Owner contact not found' });
          const otp = String(crypto.randomInt(100000, 1000000));
          contact.otpHash = sha256Hex(`${contact.id}:${otp}`);
          contact.otpExpiresAt = new Date(Date.now() + 5 * 60_000).toISOString();
          contact.otpAttempts = 0;
          await otpDeliveryAdapter({ phoneE164: contact.phoneE164, otp, contactId: contact.id });
          store.appendAudit({
            actor: sess.user.email,
            action: 'OTP_ISSUED',
            detail: `fingerprint=${contact.phoneFingerprint}`
          });
          return sendJson(res, 200, { ok: true, status: 'OTP_SENT', expiresAt: contact.otpExpiresAt });
        }

        const verifyOtpMatch = path.match(/^\/api\/v1\/admin\/owner-contacts\/([^/]+)\/otp\/verify$/);
        if (method === 'POST' && verifyOtpMatch) {
          const contact = store.state.ownerContacts.find((c) => c.id === verifyOtpMatch[1]);
          if (!contact) return sendJson(res, 404, { error: 'Owner contact not found' });
          const body = await readJsonBody(req);
          if (!contact.otpHash || !contact.otpExpiresAt) {
            return sendJson(res, 400, { error: 'No active OTP challenge' });
          }
          if (new Date(contact.otpExpiresAt).getTime() <= Date.now()) {
            return sendJson(res, 410, { error: 'OTP expired' });
          }
          if (contact.otpAttempts >= 5) {
            return sendJson(res, 429, { error: 'Maximum OTP attempts exceeded' });
          }
          contact.otpAttempts += 1;
          const candidate = sha256Hex(`${contact.id}:${String(body.otp || '')}`);
          if (!timingSafeEqualStr(candidate, contact.otpHash)) {
            store.appendAudit({ actor: sess.user.email, action: 'OTP_VERIFY_FAILED', detail: `fingerprint=${contact.phoneFingerprint}` });
            return sendJson(res, 400, { error: 'Invalid OTP code' });
          }
          contact.verificationStatus = 'VERIFIED';
          contact.verifiedAt = new Date().toISOString();
          contact.otpHash = null;
          contact.otpExpiresAt = null;
          store.appendAudit({ actor: sess.user.email, action: 'OTP_VERIFIED', detail: `fingerprint=${contact.phoneFingerprint}` });
          return sendJson(res, 200, { ok: true, contact: store.sanitizeOwnerContact(contact) });
        }

        const authAdminMatch = path.match(/^\/api\/v1\/admin\/owner-contacts\/([^/]+)\/authorize-admin$/);
        if (method === 'POST' && authAdminMatch) {
          const contact = store.state.ownerContacts.find((c) => c.id === authAdminMatch[1]);
          if (!contact) return sendJson(res, 404, { error: 'Owner contact not found' });
          if (contact.verificationStatus !== 'VERIFIED') {
            return sendJson(res, 409, { error: 'Contact must be independently VERIFIED before admin authorization' });
          }
          contact.adminAuthorized = true;
          contact.adminAuthorizedBy = sess.user.id;
          contact.adminAuthorizedAt = new Date().toISOString();
          store.appendAudit({
            actor: sess.user.email,
            action: 'ADMIN_ROLE_AUTHORIZED',
            detail: `fingerprint=${contact.phoneFingerprint}`
          });
          return sendJson(res, 200, { ok: true, contact: store.sanitizeOwnerContact(contact) });
        }

        if (method === 'GET' && path === '/api/v1/admin/audit-logs') {
          return sendJson(res, 200, { ok: true, auditLogs: store.getAuditLogs({ isSuperAdmin: true }) });
        }
      }

      return sendJson(res, 404, { error: 'Endpoint not found' });
    } catch (err) {
      const status = err.statusCode || 500;
      return sendJson(res, status, { error: status === 500 ? 'Internal server error' : err.message });
    }
  });

  return { server, store };
}

if (import.meta.url === pathToFileURL(process.argv[1] || '').href) {
  const port = Number(process.env.PORT || 4000);
  const host = process.env.HOST || '127.0.0.1';
  const { server } = createPlatformServer();
  server.listen(port, host, () => {
    console.log(`ALO Gateway Platform listening on http://${host}:${port}`);
  });
}
