import { Injectable } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import * as crypto from 'crypto';

/** SHA-256 hex digest — used for API-key/device-token/pairing/OTP hashes at rest. */
export function sha256Hex(input: string): string {
  return crypto.createHash('sha256').update(input, 'utf8').digest('hex');
}

export function randomHex(bytes = 32): string {
  return crypto.randomBytes(bytes).toString('hex');
}

/** Customer cloud API key: shown once at creation, stored only as SHA-256. */
export function generateApiKey(): { secret: string; prefix: string } {
  const secret = `alo_live_${randomHex(24)}`;
  return { secret, prefix: `${secret.slice(0, 12)}…` };
}

export function hmacSha256Hex(secret: string, payload: string): string {
  return crypto.createHmac('sha256', secret).update(payload, 'utf8').digest('hex');
}

/** Constant-time hex comparison (lengths first to avoid timingSafeEqual throw). */
export function constantTimeEqual(a: string, b: string): boolean {
  const ba = Buffer.from(a, 'utf8');
  const bb = Buffer.from(b, 'utf8');
  if (ba.length !== bb.length) return false;
  return crypto.timingSafeEqual(ba, bb);
}

export function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16);
  const derived = crypto.scryptSync(password, salt, 64) as Buffer;
  return `scrypt:${salt.toString('base64')}:${derived.toString('base64')}`;
}

export function verifyPassword(password: string, stored: string): boolean {
  const [scheme, saltB64, hashB64] = stored.split(':');
  if (scheme !== 'scrypt' || !saltB64 || !hashB64) return false;
  const expected = Buffer.from(hashB64, 'base64');
  const actual = crypto.scryptSync(password, Buffer.from(saltB64, 'base64'), expected.length) as Buffer;
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

/** AES-256-GCM vault for values that must be recoverable by the server
 *  (device HMAC secrets, webhook signing secrets, SMTP passwords).
 *  Key comes from ENCRYPTION_KEY (32 bytes, hex or base64) — never committed. */
@Injectable()
export class EncryptionVault {
  constructor(private readonly config: ConfigService) {}

  private key(): Buffer {
    const raw = this.config.get<string>('ENCRYPTION_KEY') ?? process.env.ENCRYPTION_KEY ?? '';
    const buf = /^[0-9a-fA-F]{64}$/.test(raw)
      ? Buffer.from(raw, 'hex')
      : Buffer.from(raw, 'base64');
    if (buf.length !== 32) {
      throw new Error(
        'ENCRYPTION_KEY must decode to exactly 32 bytes (64 hex chars or base64). ' +
          'Generate one with: openssl rand -hex 32',
      );
    }
    return buf;
  }

  encrypt(plaintext: string): string {
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', this.key(), iv);
    const ct = Buffer.concat([cipher.update(plaintext, 'utf8'), cipher.final()]);
    const tag = cipher.getAuthTag();
    return `${iv.toString('base64')}.${tag.toString('base64')}.${ct.toString('base64')}`;
  }

  decrypt(stored: string): string {
    const [ivB64, tagB64, ctB64] = stored.split('.');
    if (!ivB64 || !tagB64 || !ctB64) throw new Error('Malformed encrypted value');
    const decipher = crypto.createDecipheriv(
      'aes-256-gcm',
      this.key(),
      Buffer.from(ivB64, 'base64'),
    );
    decipher.setAuthTag(Buffer.from(tagB64, 'base64'));
    return Buffer.concat([
      decipher.update(Buffer.from(ctB64, 'base64')),
      decipher.final(),
    ]).toString('utf8');
  }
}

/** E.164-ish validation mirroring the Android app (optional +, 7–15 digits). */
export function normalizePhone(raw: string): string | null {
  const trimmed = (raw ?? '').trim();
  const hasPlus = trimmed.startsWith('+');
  const digits = trimmed.replace(/\D/g, '');
  if (!/^[1-9]\d{6,14}$/.test(digits)) return null;
  return hasPlus ? `+${digits}` : digits;
}

export function isValidPhone(raw: string): boolean {
  return normalizePhone(raw) !== null;
}

/** SMS segment estimate mirroring the Android fallback calculator. */
export function estimateSegments(body: string): number {
  if (!body) return 1;
  const unicode = [...body].some((ch) => (ch.codePointAt(0) ?? 0) > 127);
  const single = unicode ? 70 : 160;
  const multi = unicode ? 67 : 153;
  if (body.length <= single) return 1;
  return Math.ceil(body.length / multi);
}

export function maskPhone(phone: string): string {
  const digits = phone.replace(/\D/g, '');
  return `+•••${digits.slice(-2)}`;
}

export function maskEmail(email: string): string {
  const at = email.indexOf('@');
  if (at <= 0) return '***';
  return `${email[0]}***${email.slice(at)}`;
}

/** HTTPS-only URL validation with structured parsing (no embedded credentials). */
export function isValidHttpsUrl(raw: string): boolean {
  try {
    const u = new URL(raw.trim());
    return (
      u.protocol === 'https:' &&
      !u.username &&
      !u.password &&
      u.hostname.length > 0 &&
      (u.port === '' || (Number(u.port) >= 1 && Number(u.port) <= 65535))
    );
  } catch {
    return false;
  }
}
