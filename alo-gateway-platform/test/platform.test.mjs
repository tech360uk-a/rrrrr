import assert from 'node:assert/strict';
import { after, before, describe, it } from 'node:test';
import { signWebhookPayload, verifyWebhookSignature } from '../src/security.mjs';
import { createPlatformServer } from '../src/server.mjs';
import { createStore } from '../src/store.mjs';

let server;
let baseUrl;
let deliveredOtps = [];

before(async () => {
  const store = createStore({ filePath: null });
  const built = createPlatformServer({
    store,
    ownerBootstrapEnv: '01900000001,01900000002',
    superAdminPasscode: '',
    otpDeliveryAdapter: async ({ phoneE164, otp, contactId }) => {
      deliveredOtps.push({ phoneE164, otp, contactId });
    }
  });
  server = built.server;
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  baseUrl = `http://127.0.0.1:${addr.port}`;

  // Rerun bootstrap to verify idempotency does not duplicate records.
  const rerun = built.store.bootstrapOwnerContacts('01900000001,01900000002');
  assert.equal(rerun.seeded, 0);
  assert.equal(rerun.skipped, 2);
});

after(async () => {
  await new Promise((resolve) => server.close(resolve));
});

async function api(path, { method = 'GET', token = null, body = undefined, headers = {} } = {}) {
  const reqHeaders = { ...headers };
  if (token) reqHeaders.Authorization = `Bearer ${token}`;
  if (body !== undefined) reqHeaders['Content-Type'] = 'application/json';
  const res = await fetch(`${baseUrl}${path}`, {
    method,
    headers: reqHeaders,
    body: body !== undefined ? JSON.stringify(body) : undefined
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* HTML response */ }
  return { status: res.status, headers: res.headers, json, text };
}

describe('ALO Gateway Independent Platform E2E & Security Suite', () => {
  it('serves health, CSP-hardened dashboards, and blocks unverified debug APKs', async () => {
    const health = await api('/api/v1/health');
    assert.equal(health.status, 200);
    assert.equal(health.json.ok, true);

    const dash = await api('/dashboard');
    assert.equal(dash.status, 200);
    assert.match(dash.headers.get('content-security-policy') || '', /default-src 'self'/);

    const admin = await api('/admin');
    assert.equal(admin.status, 200);
    assert.match(admin.text, /Super Admin/);

    const rel = await api('/api/v1/releases/latest');
    assert.equal(rel.status, 503);
    assert.equal(rel.json.status, 'BLOCKED');
  });

  it('runs full customer lifecycle with org isolation, API key revocation, QR replay rejection, atomic job claim, STOP suppression, HMAC webhooks, and device revocation', async () => {
    // 1. Register Customer A and Customer B
    const regA = await api('/api/v1/auth/register', {
      method: 'POST',
      body: { email: 'alice@example.org', password: 'StrongPassword#123', organizationName: 'Org Alpha' }
    });
    assert.equal(regA.status, 201);

    const regB = await api('/api/v1/auth/register', {
      method: 'POST',
      body: { email: 'bob@example.org', password: 'StrongPassword#456', organizationName: 'Org Beta' }
    });
    assert.equal(regB.status, 201);

    // 2. Login + Refresh Rotation
    const loginA = await api('/api/v1/auth/login', {
      method: 'POST',
      body: { email: 'alice@example.org', password: 'StrongPassword#123' }
    });
    assert.equal(loginA.status, 200);
    const refA = await api('/api/v1/auth/refresh', {
      method: 'POST',
      body: { refreshToken: loginA.json.refreshToken }
    });
    assert.equal(refA.status, 200);
    const tokenA = refA.json.accessToken;

    // Old refresh token cannot be reused
    const refReuse = await api('/api/v1/auth/refresh', {
      method: 'POST',
      body: { refreshToken: loginA.json.refreshToken }
    });
    assert.equal(refReuse.status, 401);

    const loginB = await api('/api/v1/auth/login', {
      method: 'POST',
      body: { email: 'bob@example.org', password: 'StrongPassword#456' }
    });
    const tokenB = loginB.json.accessToken;

    // 3. Server-generated Cloud API Key + scope check
    const keyRes = await api('/api/v1/api-keys', {
      method: 'POST',
      token: tokenA,
      body: { label: 'CRM Integration', scopes: ['messages:send', 'messages:read', 'usage:read'] }
    });
    assert.equal(keyRes.status, 201);
    const apiKeyA = keyRes.json.apiKey;
    const keyIdA = keyRes.json.metadata.id;
    assert.match(apiKeyA, /^alo_live_/);

    // API key lacking devices:read scope is rejected with 403
    const deniedScope = await api('/api/v1/devices', { token: apiKeyA });
    assert.equal(deniedScope.status, 403);

    // 4. Single-use QR Pairing + Replay Rejection
    const pair = await api('/api/v1/pairing-sessions', { method: 'POST', token: tokenA });
    assert.equal(pair.status, 201);
    assert.match(pair.json.qrUri, /^alo:\/\/enroll\?token=/);

    const claim1 = await api('/api/v1/pairing-sessions/claim', {
      method: 'POST',
      body: { pairingToken: pair.json.pairingToken, deviceName: 'Pixel Gateway 1' }
    });
    assert.equal(claim1.status, 201);
    const devToken1 = claim1.json.deviceToken;
    const devId1 = claim1.json.device.id;

    // Replay rejected!
    const replay = await api('/api/v1/pairing-sessions/claim', {
      method: 'POST',
      body: { pairingToken: pair.json.pairingToken, deviceName: 'Rogue Phone' }
    });
    assert.equal(replay.status, 409);

    // Second device in Org A to test atomic claim competition
    const pair2 = await api('/api/v1/pairing-sessions', { method: 'POST', token: tokenA });
    const claim2 = await api('/api/v1/pairing-sessions/claim', {
      method: 'POST',
      body: { pairingToken: pair2.json.pairingToken, deviceName: 'Pixel Gateway 2' }
    });
    const devToken2 = claim2.json.deviceToken;

    // 5. Webhook SSRF Rejection + Valid HTTPS Creation
    const ssrf = await api('/api/v1/webhooks', {
      method: 'POST',
      token: tokenA,
      body: { url: 'https://127.0.0.1/internal' }
    });
    assert.equal(ssrf.status, 400);

    const hook = await api('/api/v1/webhooks', {
      method: 'POST',
      token: tokenA,
      body: { url: 'https://crm.example.org/webhooks/sms' }
    });
    assert.equal(hook.status, 201);
    const whSecret = hook.json.webhook.signingSecret;
    const ts = Math.floor(Date.now() / 1000);
    const sig = signWebhookPayload(whSecret, ts, '{"event":"test"}');
    assert.equal(verifyWebhookSignature(whSecret, ts, '{"event":"test"}', sig), true);
    assert.equal(verifyWebhookSignature(whSecret, ts, '{"event":"tampered"}', sig), false);

    // 6. Send SMS with Idempotency-Key + Conflict 409
    const send1 = await api('/api/v1/messages/send', {
      method: 'POST',
      token: apiKeyA,
      headers: { 'Idempotency-Key': 'order-1001' },
      body: { to: '01900000010', message: 'Order confirmed.' }
    });
    assert.equal(send1.status, 202);

    const sendDup = await api('/api/v1/messages/send', {
      method: 'POST',
      token: apiKeyA,
      headers: { 'Idempotency-Key': 'order-1001' },
      body: { to: '01900000010', message: 'Order confirmed.' }
    });
    assert.equal(sendDup.status, 200);
    assert.equal(sendDup.json.duplicate, true);

    const sendConflict = await api('/api/v1/messages/send', {
      method: 'POST',
      token: apiKeyA,
      headers: { 'Idempotency-Key': 'order-1001' },
      body: { to: '01900000010', message: 'Different payload!' }
    });
    assert.equal(sendConflict.status, 409);

    // Organization isolation: Org B cannot see Org A messages
    const msgsB = await api('/api/v1/messages', { token: tokenB });
    assert.equal(msgsB.status, 200);
    assert.equal(msgsB.json.messages.length, 0);

    // 7. Atomic job claiming: only ONE device gets the job
    const job1 = await api('/api/v1/jobs/claim', { method: 'POST', token: devToken1 });
    const job2 = await api('/api/v1/jobs/claim', { method: 'POST', token: devToken2 });
    assert.ok(job1.json.job);
    assert.equal(job2.json.job, null);

    const statusSync = await api(`/api/v1/jobs/${job1.json.job.id}/status`, {
      method: 'POST',
      token: devToken1,
      body: { status: 'DELIVERED', detail: 'Carrier PDU confirmed' }
    });
    assert.equal(statusSync.status, 200);
    assert.equal(statusSync.json.webhooksQueued, 1);

    // 8. Inbound STOP suppresses future marketing/outbound sends
    const stopRes = await api('/api/v1/inbound', {
      method: 'POST',
      token: devToken1,
      body: { from: '01900000011', message: 'STOP' }
    });
    assert.equal(stopRes.status, 201);
    assert.equal(stopRes.json.keywordHandled, true);

    const blockedSend = await api('/api/v1/messages/send', {
      method: 'POST',
      token: apiKeyA,
      body: { to: '01900000011', message: 'Promo test' }
    });
    assert.equal(blockedSend.status, 422);

    // Campaign enforces BOTH suppression and explicit consent
    await api('/api/v1/contacts', {
      method: 'POST',
      token: tokenA,
      body: { phone: '01900000012', fullName: 'Consented User', marketingConsent: true, consentSource: 'web_opt_in' }
    });
    const camp = await api('/api/v1/campaigns', {
      method: 'POST',
      token: tokenA,
      body: {
        name: 'Launch Campaign',
        message: 'Authorized update',
        recipients: ['01900000011', '01900000012', '01900000013']
      }
    });
    assert.equal(camp.status, 201);
    assert.equal(camp.json.campaign.enqueued, 1);
    assert.equal(camp.json.campaign.skippedSuppressed, 1);
    assert.equal(camp.json.campaign.skippedNoConsent, 1);

    // 9. API key revocation immediately blocks access
    const revokeKey = await api(`/api/v1/api-keys/${keyIdA}`, { method: 'DELETE', token: tokenA });
    assert.equal(revokeKey.status, 200);
    const afterKeyRevoke = await api('/api/v1/messages', { token: apiKeyA });
    assert.equal(afterKeyRevoke.status, 401);

    // 10. Device revocation immediately blocks heartbeat/reconnect
    const revokeDev = await api(`/api/v1/devices/${devId1}/revoke`, { method: 'POST', token: tokenA });
    assert.equal(revokeDev.status, 200);
    const afterDevRevoke = await api('/api/v1/devices/heartbeat', {
      method: 'POST',
      token: devToken1,
      body: { batteryPercent: 80 }
    });
    assert.equal(afterDevRevoke.status, 401);

    // 11. Super Admin claim, Owner Contact independent OTP verification, explicit admin auth gate & audit log
    const nonAdminDenied = await api('/api/v1/admin/owner-contacts', { token: tokenB });
    assert.equal(nonAdminDenied.status, 403);

    const claimAdmin = await api('/api/v1/admin/bootstrap-claim', { method: 'POST', token: tokenA, body: {} });
    assert.equal(claimAdmin.status, 200);

    // Second claim rejected (409)
    const claimAgain = await api('/api/v1/admin/bootstrap-claim', { method: 'POST', token: tokenB, body: {} });
    assert.equal(claimAgain.status, 409);

    const contacts = await api('/api/v1/admin/owner-contacts', { token: tokenA });
    assert.equal(contacts.status, 200);
    assert.equal(contacts.json.ownerContacts.length, 2);
    assert.equal(contacts.json.ownerContacts[0].verificationStatus, 'PENDING_VERIFICATION');
    assert.equal(contacts.json.ownerContacts[0].adminAuthorized, false);
    assert.equal(contacts.json.ownerContacts[0].marketingConsent, false);

    // Cannot authorize admin before independent OTP verification
    const premature = await api(`/api/v1/admin/owner-contacts/${contacts.json.ownerContacts[0].id}/authorize-admin`, {
      method: 'POST',
      token: tokenA
    });
    assert.equal(premature.status, 409);

    // Issue + verify OTP independently for contact 1 (contact 2 remains PENDING_VERIFICATION)
    const c1 = contacts.json.ownerContacts[0].id;
    const issued = await api(`/api/v1/admin/owner-contacts/${c1}/otp/issue`, { method: 'POST', token: tokenA });
    assert.equal(issued.status, 200);
    assert.equal(deliveredOtps.length, 1);

    const verified = await api(`/api/v1/admin/owner-contacts/${c1}/otp/verify`, {
      method: 'POST',
      token: tokenA,
      body: { otp: deliveredOtps[0].otp }
    });
    assert.equal(verified.status, 200);
    assert.equal(verified.json.contact.verificationStatus, 'VERIFIED');
    assert.equal(verified.json.contact.adminAuthorized, false); // Still requires explicit authorization!

    const authorized = await api(`/api/v1/admin/owner-contacts/${c1}/authorize-admin`, {
      method: 'POST',
      token: tokenA
    });
    assert.equal(authorized.status, 200);
    assert.equal(authorized.json.contact.adminAuthorized, true);

    // Contact 2 remains untouched and pending
    const contactsAfter = await api('/api/v1/admin/owner-contacts', { token: tokenA });
    assert.equal(contactsAfter.json.ownerContacts[1].verificationStatus, 'PENDING_VERIFICATION');

    // Audit logs never contain raw OTP codes
    const audit = await api('/api/v1/admin/audit-logs', { token: tokenA });
    assert.equal(audit.status, 200);
    assert.ok(audit.json.auditLogs.length >= 6);
    assert.equal(JSON.stringify(audit.json.auditLogs).includes(deliveredOtps[0].otp), false);
  });
});
