import crypto from 'node:crypto';
import net from 'node:net';

export function sha256Hex(value) {
  return crypto.createHash('sha256').update(String(value)).digest('hex');
}

export function generateToken(prefix = 'alo', byteLength = 24) {
  return `${prefix}_${crypto.randomBytes(byteLength).toString('base64url')}`;
}

export function hashPassword(password) {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(String(password), salt, 64).toString('hex');
  return `scrypt:${salt}:${derived}`;
}

export function verifyPassword(password, storedHash) {
  if (!storedHash || typeof storedHash !== 'string') return false;
  const parts = storedHash.split(':');
  if (parts.length !== 3 || parts[0] !== 'scrypt') return false;
  const [, salt, expectedHex] = parts;
  const actualBuf = crypto.scryptSync(String(password), salt, 64);
  const expectedBuf = Buffer.from(expectedHex, 'hex');
  if (actualBuf.length !== expectedBuf.length) return false;
  return crypto.timingSafeEqual(actualBuf, expectedBuf);
}

export function timingSafeEqualStr(a, b) {
  const bufA = Buffer.from(String(a));
  const bufB = Buffer.from(String(b));
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

export function signWebhookPayload(secret, timestampSec, rawBody) {
  const signedContent = `${timestampSec}.${rawBody}`;
  return crypto.createHmac('sha256', String(secret)).update(signedContent).digest('hex');
}

export function verifyWebhookSignature(secret, timestampSec, rawBody, signatureHex, maxSkewSec = 300) {
  const nowSec = Math.floor(Date.now() / 1000);
  if (Math.abs(nowSec - Number(timestampSec)) > maxSkewSec) return false;
  const expected = signWebhookPayload(secret, timestampSec, rawBody);
  return timingSafeEqualStr(expected, String(signatureHex));
}

export function normalizeBdOrE164(raw) {
  if (!raw || typeof raw !== 'string') return null;
  const cleaned = raw.trim().replace(/[\s\-()]/g, '');
  if (/^01[3-9]\d{8}$/.test(cleaned)) return `+880${cleaned.slice(1)}`;
  if (/^8801[3-9]\d{8}$/.test(cleaned)) return `+${cleaned}`;
  if (/^\+[1-9]\d{7,14}$/.test(cleaned)) return cleaned;
  return null;
}

export function phoneFingerprint(e164) {
  return sha256Hex(e164).slice(0, 12);
}

export function isPrivateOrReservedIp(ip) {
  if (net.isIPv4(ip)) {
    const [a, b] = ip.split('.').map(Number);
    if (a === 10 || a === 127 || a === 0) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
    return false;
  }
  if (net.isIPv6(ip)) {
    const low = ip.toLowerCase();
    return low === '::1' || low === '::' || low.startsWith('fc') || low.startsWith('fd') || low.startsWith('fe80');
  }
  return false;
}

export function validateWebhookTargetUrl(rawUrl) {
  let parsed;
  try {
    parsed = new URL(String(rawUrl));
  } catch {
    return { ok: false, reason: 'Invalid webhook URL' };
  }
  if (parsed.protocol !== 'https:') {
    return { ok: false, reason: 'Webhook URL must use HTTPS' };
  }
  if (parsed.username || parsed.password) {
    return { ok: false, reason: 'Webhook URL must not embed credentials' };
  }
  const host = parsed.hostname.toLowerCase();
  if (host === 'localhost' || host.endsWith('.local') || host.endsWith('.internal')) {
    return { ok: false, reason: 'Loopback and internal webhook hosts are blocked' };
  }
  if (net.isIP(host) && isPrivateOrReservedIp(host)) {
    return { ok: false, reason: 'Private, loopback, and metadata IP addresses are blocked' };
  }
  return { ok: true, url: parsed.toString() };
}

export function escapeHtml(str) {
  return String(str ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}
