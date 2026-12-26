# ALO Gateway — 1-Page Quickstart Integration Guide

Connect **any** external app (e.g., `aloeducation.com`, `alaminn.info`, `alolabs.net`, Hostinger PHP, Next.js, Node.js) to your standalone **`platform/`** instance using **one Base URL + one scoped API key (`alo_live_...`)**.

> **Canonical backend:** `platform/` (ignore archived `alo-gateway-platform/`).

---

## 1. Environment Variables (`.env`)

Never commit real API keys to Git. Store them in your host's environment/Secrets panel:

```env
ALO_GATEWAY_URL=https://gateway.yourdomain.com
ALO_GATEWAY_API_KEY=alo_live_YOUR_SCOPED_KEY
ALO_WEBHOOK_SECRET=whsec_from_dashboard_shown_once
```

Auth header (either works):
- `x-api-key: alo_live_...`
- `Authorization: Bearer alo_live_...`

---

## 2. Endpoints (`/api/communication/v1/`)

| Method | Path | Scope | Purpose |
|---|---|---|---|
| `GET` | `/health` | Public | Full readiness check (`db: ok`, `redis: ok`) |
| `GET` | `/api/communication/v1/health` | Public | Communication API liveness check |
| `GET` | `/api/communication/v1/usage` | `usage:read` | Monthly SMS/OTP/email usage & quota |
| `POST` | `/api/communication/v1/sms/send` | `sms:send` | Queue outbound SMS (`{ to, message, simSlot?, idempotencyKey? }`) |
| `POST` | `/api/communication/v1/otp/send` | `otp:send` | Generate & send OTP (`{ to, channel?, purpose? }`) |
| `POST` | `/api/communication/v1/otp/verify` | `otp:verify` | Verify OTP (`{ to, code, purpose? }`) |
| `POST` | `/api/communication/v1/email/send` | `email:send` | Queue email via SMTP (`{ to, subject, text, html? }`) |

---

## 3. Copy-Paste Examples

### cURL
```bash
# Send SMS
curl -X POST "$ALO_GATEWAY_URL/api/communication/v1/sms/send" \
  -H "Content-Type: application/json" \
  -H "x-api-key: $ALO_GATEWAY_API_KEY" \
  -d '{"to":"+8801XXXXXXXXX","message":"Hello from ALO Gateway","simSlot":0}'

# Send & Verify OTP
curl -X POST "$ALO_GATEWAY_URL/api/communication/v1/otp/send" \
  -H "Content-Type: application/json" \
  -H "x-api-key: $ALO_GATEWAY_API_KEY" \
  -d '{"to":"+8801XXXXXXXXX","channel":"sms","purpose":"login"}'

curl -X POST "$ALO_GATEWAY_URL/api/communication/v1/otp/verify" \
  -H "Content-Type: application/json" \
  -H "x-api-key: $ALO_GATEWAY_API_KEY" \
  -d '{"to":"+8801XXXXXXXXX","code":"123456","purpose":"login"}'

# Readiness Check
curl "$ALO_GATEWAY_URL/health"
```

### Node.js / Next.js (App Router / Server Action)
```ts
const GATEWAY = process.env.ALO_GATEWAY_URL!;
const API_KEY = process.env.ALO_GATEWAY_API_KEY!;

export async function sendSms(to: string, message: string) {
  const res = await fetch(`${GATEWAY}/api/communication/v1/sms/send`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'x-api-key': API_KEY },
    body: JSON.stringify({ to, message, idempotencyKey: crypto.randomUUID() }),
  });
  if (!res.ok) throw new Error(`Gateway HTTP ${res.status}: ${await res.text()}`);
  return res.json(); // { ok, requestId, messageId, status }
}

export async function sendOtp(to: string, channel: 'sms' | 'email' = 'sms') {
  const res = await fetch(`${GATEWAY}/api/communication/v1/otp/send`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'x-api-key': API_KEY },
    body: JSON.stringify({ to, channel, purpose: 'login' }),
  });
  return res.json();
}
```

### PHP (Hostinger Shared / VPS Hosting)
```php
<?php
$gateway = rtrim(getenv('ALO_GATEWAY_URL'), '/');
$apiKey  = getenv('ALO_GATEWAY_API_KEY');

function aloPost(string $path, array $data): array {
    global $gateway, $apiKey;
    $ch = curl_init($gateway . $path);
    curl_setopt_array($ch, [
        CURLOPT_POST           => true,
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_TIMEOUT        => 15,
        CURLOPT_HTTPHEADER     => ['Content-Type: application/json', 'x-api-key: ' . $apiKey],
        CURLOPT_POSTFIELDS     => json_encode($data),
    ]);
    $raw  = curl_exec($ch);
    $code = curl_getinfo($ch, CURLINFO_HTTP_CODE);
    curl_close($ch);
    if ($code < 200 || $code >= 300) {
        throw new RuntimeException("ALO Gateway HTTP {$code}: {$raw}");
    }
    return json_decode($raw ?: '{}', true) ?: [];
}

$sms = aloPost('/api/communication/v1/sms/send', [
    'to' => '+8801XXXXXXXXX',
    'message' => 'Your order is confirmed.',
]);
```

---

## 4. Webhook Verification (HMAC-SHA256)

Every webhook request includes:
- `x-alo-event`: e.g. `message.sent`, `message.delivered`, `message.failed`, `message.received`
- `x-alo-signature`: `sha256=<hex>`
- `x-alo-attempt`: `1`–`3`

Verify in Node.js:
```ts
import crypto from 'node:crypto';

export function verifyAloWebhook(rawBody: string, headerSig: string, secret: string): boolean {
  const expected = 'sha256=' + crypto.createHmac('sha256', secret).update(rawBody).digest('hex');
  return crypto.timingSafeEqual(Buffer.from(expected), Buffer.from(headerSig));
}
```

---

## 5. Pair the Android Gateway Phone

1. Open the dashboard → **Pair device (QR)** → **Generate pairing QR**.
2. In the Android app: grant **SMS**, **Phone State**, and **Notifications** permissions → **Enroll / Pair** → scan QR.
3. Confirm mode is **Platform Enroll** (`/api/internal/communication/devices/enroll`) — this issues both `deviceToken` and `deviceSecret` required for HMAC-SHA256 heartbeats (`HTTP 200`).
4. Tap **Send Heartbeat** and verify the device shows **ACTIVE** in the dashboard.
