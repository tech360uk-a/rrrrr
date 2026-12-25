import {
  constantTimeEqual,
  estimateSegments,
  generateApiKey,
  hashPassword,
  hmacSha256Hex,
  isValidHttpsUrl,
  maskEmail,
  maskPhone,
  normalizePhone,
  sha256Hex,
  verifyPassword,
} from './security';
import { RateLimitService } from './rate-limit';

describe('security helpers', () => {
  it('hashes api keys deterministically and prefixes are partial', () => {
    const { secret, prefix } = generateApiKey();
    expect(secret.startsWith('alo_live_')).toBe(true);
    expect(secret.length).toBeGreaterThan(40);
    expect(prefix).not.toContain(secret.slice(20));
    expect(sha256Hex(secret)).toMatch(/^[0-9a-f]{64}$/);
  });

  it('constant-time equality handles length mismatch', () => {
    expect(constantTimeEqual('abc', 'abc')).toBe(true);
    expect(constantTimeEqual('abc', 'abd')).toBe(false);
    expect(constantTimeEqual('abc', 'abcd')).toBe(false);
  });

  it('hmac matches device signature vectors', () => {
    const sig = hmacSha256Hex('secret', 'device1:123:heartbeat');
    expect(sig).toHaveLength(64);
    expect(sig).toBe(hmacSha256Hex('secret', 'device1:123:heartbeat'));
    expect(sig).not.toBe(hmacSha256Hex('secret', 'device1:124:heartbeat'));
  });

  it('password scrypt round-trips', () => {
    const stored = hashPassword('correct horse battery staple');
    expect(verifyPassword('correct horse battery staple', stored)).toBe(true);
    expect(verifyPassword('wrong', stored)).toBe(false);
    expect(verifyPassword('anything', 'not-a-hash')).toBe(false);
  });

  it('normalizes E.164 phones and rejects invalid input', () => {
    expect(normalizePhone('+880 1711-000101')).toBe('+8801711000101');
    expect(normalizePhone('8801711000101')).toBe('8801711000101');
    expect(normalizePhone('0123')).toBeNull();
    expect(normalizePhone('')).toBeNull();
    expect(normalizePhone('not-a-phone')).toBeNull();
  });

  it('estimates SMS segments (GSM + unicode)', () => {
    expect(estimateSegments('hello')).toBe(1);
    expect(estimateSegments('a'.repeat(160))).toBe(1);
    expect(estimateSegments('a'.repeat(161))).toBe(2);
    expect(estimateSegments('আ'.repeat(71))).toBe(2);
  });

  it('masks phone and email for logs', () => {
    expect(maskPhone('+8801711000101')).toBe('+•••01');
    expect(maskEmail('user@example.com')).toBe('u***@example.com');
  });

  it('validates HTTPS webhook URLs strictly', () => {
    expect(isValidHttpsUrl('https://hooks.example.com/x')).toBe(true);
    expect(isValidHttpsUrl('http://hooks.example.com/x')).toBe(false);
    expect(isValidHttpsUrl('https://user:pass@hooks.example.com/x')).toBe(false);
    expect(isValidHttpsUrl('not a url')).toBe(false);
  });
});

describe('RateLimitService', () => {
  it('allows up to max and blocks beyond within window', () => {
    const svc = new RateLimitService();
    const t0 = 1_000_000;
    expect(svc.tryAcquire('k', 3, 1000, t0)).toBe(true);
    expect(svc.tryAcquire('k', 3, 1000, t0 + 10)).toBe(true);
    expect(svc.tryAcquire('k', 3, 1000, t0 + 20)).toBe(true);
    expect(svc.tryAcquire('k', 3, 1000, t0 + 30)).toBe(false);
    // window expires
    expect(svc.tryAcquire('k', 3, 1000, t0 + 1001)).toBe(true);
  });

  it('reset clears the window', () => {
    const svc = new RateLimitService();
    expect(svc.tryAcquire('k', 1, 10_000, 0)).toBe(true);
    expect(svc.tryAcquire('k', 1, 10_000, 1)).toBe(false);
    svc.reset('k');
    expect(svc.tryAcquire('k', 1, 10_000, 2)).toBe(true);
  });
});
