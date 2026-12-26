'use client';

import { useEffect, useState } from 'react';
import { apiDelete, apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime, statusBadge } from '@/lib/ui';

const ALL_SCOPES = [
  'sms:send', 'sms:read', 'otp:send', 'otp:verify', 'email:send',
  'usage:read', 'devices:read', 'inbox:read', 'campaigns:write',
  'contacts:write', 'webhooks:write',
];

export default function ApiKeysPage() {
  const [keys, setKeys] = useState<any[]>([]);
  const [name, setName] = useState('');
  const [scopes, setScopes] = useState<string[]>(['sms:send', 'sms:read']);
  const [error, setError] = useState<string | null>(null);
  const [secretOnce, setSecretOnce] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [snippetTab, setSnippetTab] = useState<'curl' | 'node' | 'php'>('curl');
  const [copied, setCopied] = useState(false);
  const [baseUrl, setBaseUrl] = useState('https://gateway.yourdomain.com');

  useEffect(() => {
    if (typeof window !== 'undefined' && window.location?.origin) {
      setBaseUrl(window.location.origin);
    }
  }, []);

  const displayKey = secretOnce ?? 'alo_live_YOUR_API_KEY';

  const snippets: Record<'curl' | 'node' | 'php', string> = {
    curl: `# 1. Send SMS
curl -X POST "${baseUrl}/api/communication/v1/sms/send" \\
  -H "Content-Type: application/json" \\
  -H "x-api-key: ${displayKey}" \\
  -d '{"to":"+8801XXXXXXXXX","message":"Hello from ALO Gateway","simSlot":0}'

# 2. Send OTP
curl -X POST "${baseUrl}/api/communication/v1/otp/send" \\
  -H "Content-Type: application/json" \\
  -H "x-api-key: ${displayKey}" \\
  -d '{"to":"+8801XXXXXXXXX","channel":"sms","purpose":"login"}'

# 3. Verify OTP
curl -X POST "${baseUrl}/api/communication/v1/otp/verify" \\
  -H "Content-Type: application/json" \\
  -H "x-api-key: ${displayKey}" \\
  -d '{"to":"+8801XXXXXXXXX","code":"123456","purpose":"login"}'

# 4. Usage & Health
curl "${baseUrl}/api/communication/v1/usage" -H "x-api-key: ${displayKey}"
curl "${baseUrl}/health"`,
    node: `// Next.js / Node.js (.env: ALO_GATEWAY_URL=${baseUrl}, ALO_GATEWAY_API_KEY=${displayKey})
const GATEWAY_URL = process.env.ALO_GATEWAY_URL!;
const API_KEY = process.env.ALO_GATEWAY_API_KEY!;

export async function sendSms(to: string, message: string, simSlot?: number) {
  const res = await fetch(\`\${GATEWAY_URL}/api/communication/v1/sms/send\`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-api-key': API_KEY,
    },
    body: JSON.stringify({ to, message, simSlot, idempotencyKey: crypto.randomUUID() }),
  });
  if (!res.ok) throw new Error(\`Gateway error \${res.status}: \${await res.text()}\`);
  return res.json();
}

export async function sendOtp(to: string, channel: 'sms' | 'email' = 'sms') {
  const res = await fetch(\`\${GATEWAY_URL}/api/communication/v1/otp/send\`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'x-api-key': API_KEY },
    body: JSON.stringify({ to, channel, purpose: 'login' }),
  });
  return res.json();
}

export async function verifyOtp(to: string, code: string) {
  const res = await fetch(\`\${GATEWAY_URL}/api/communication/v1/otp/verify\`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'x-api-key': API_KEY },
    body: JSON.stringify({ to, code, purpose: 'login' }),
  });
  return res.json();
}`,
    php: `<?php
// Hostinger / PHP (store credentials in server .env, never commit secrets)
$gatewayUrl = getenv('ALO_GATEWAY_URL') ?: '${baseUrl}';
$apiKey     = getenv('ALO_GATEWAY_API_KEY') ?: '${displayKey}';

function aloGatewayPost(string $path, array $payload): array {
    global $gatewayUrl, $apiKey;
    $ch = curl_init(rtrim($gatewayUrl, '/') . $path);
    curl_setopt_array($ch, [
        CURLOPT_POST           => true,
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_TIMEOUT        => 15,
        CURLOPT_HTTPHEADER     => [
            'Content-Type: application/json',
            'x-api-key: ' . $apiKey,
        ],
        CURLOPT_POSTFIELDS     => json_encode($payload),
    ]);
    $raw = curl_exec($ch);
    $http = curl_getinfo($ch, CURLINFO_HTTP_CODE);
    curl_close($ch);
    if ($http < 200 || $http >= 300) {
        throw new RuntimeException("ALO Gateway HTTP {$http}: {$raw}");
    }
    return json_decode($raw ?: '{}', true) ?: [];
}

// Send SMS
$sms = aloGatewayPost('/api/communication/v1/sms/send', [
    'to'      => '+8801XXXXXXXXX',
    'message' => 'Hello from Hostinger PHP!',
]);

// Send OTP
$otp = aloGatewayPost('/api/communication/v1/otp/send', [
    'to'      => '+8801XXXXXXXXX',
    'channel' => 'sms',
    'purpose' => 'login',
]);`,
  };

  async function copySnippet() {
    try {
      await navigator.clipboard.writeText(snippets[snippetTab]);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setError('Clipboard copy failed — select and copy manually.');
    }
  }

  async function load() {
    try {
      setKeys(await apiGet<any[]>('/v1/api-keys'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load API keys');
    }
  }

  useEffect(() => { void load(); }, []);

  function toggleScope(s: string) {
    setScopes((prev) => (prev.includes(s) ? prev.filter((x) => x !== s) : [...prev, s]));
  }

  async function create(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSecretOnce(null); setNotice(null);
    try {
      const res = await apiPost<any>('/v1/api-keys', { name, scopes });
      setSecretOnce(res.secret);
      setName('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Create failed');
    }
  }

  async function rotate(id: string) {
    setBusyId(id); setError(null); setSecretOnce(null);
    try {
      const res = await apiPost<any>(`/v1/api-keys/${id}/rotate`, {});
      setSecretOnce(res.secret);
      setNotice('Old key revoked; store the new secret now — it will not be shown again.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Rotate failed');
    } finally {
      setBusyId(null);
    }
  }

  async function revoke(id: string) {
    setBusyId(id); setError(null);
    try {
      await apiDelete(`/v1/api-keys/${id}`);
      setNotice('API key revoked.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Revoke failed');
    } finally {
      setBusyId(null);
    }
  }

  return (
    <>
      <h2>API keys</h2>
      <p className="muted">
        Keys are shown once at creation and stored only as hashes. Send them as
        <span className="mono"> x-api-key </span> or <span className="mono">Authorization: Bearer alo_live_…</span> over HTTPS.
      </p>
      <ErrorBox error={error} />
      {secretOnce && (
        <div className="success">
          <strong>Copy this secret now — it will not be shown again:</strong>
          <div className="mono" style={{ marginTop: 6 }}>{secretOnce}</div>
        </div>
      )}
      <SuccessBox message={notice} />

      <form className="card" onSubmit={create}>
        <label htmlFor="kname">Key name</label>
        <input id="kname" required value={name} onChange={(e) => setName(e.target.value)} placeholder="Production backend" />
        <label>Scopes</label>
        <div className="row">
          {ALL_SCOPES.map((s) => (
            <label key={s} style={{ display: 'flex', gap: 6, alignItems: 'center', margin: 0, color: 'var(--text)' }}>
              <input
                type="checkbox"
                style={{ width: 'auto' }}
                checked={scopes.includes(s)}
                onChange={() => toggleScope(s)}
              />
              <span className="mono">{s}</span>
            </label>
          ))}
        </div>
        <div style={{ marginTop: 12 }}><button type="submit">Create API key</button></div>
      </form>

      <div className="card">
        {keys.length === 0 ? <p className="muted">No API keys yet.</p> : (
          <table>
            <thead><tr><th>Name</th><th>Prefix</th><th>Scopes</th><th>Status</th><th>Requests</th><th>Last used</th><th>Actions</th></tr></thead>
            <tbody>
              {keys.map((k) => (
                <tr key={k.id}>
                  <td>{k.name}</td>
                  <td className="mono">{k.keyPrefix}</td>
                  <td className="mono">{(k.scopes ?? []).join(', ')}</td>
                  <td>{statusBadge(k.isActive ? 'ACTIVE' : 'REVOKED')}</td>
                  <td>{k.requestCount}</td>
                  <td>{formatTime(k.lastUsedAt)}</td>
                  <td>
                    {k.isActive && (
                      <span className="row">
                        <button className="secondary" disabled={busyId === k.id} onClick={() => void rotate(k.id)}>Rotate</button>
                        <button className="danger" disabled={busyId === k.id} onClick={() => void revoke(k.id)}>Revoke</button>
                      </span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      <div className="card">
        <div className="row" style={{ alignItems: 'center', marginBottom: 10 }}>
          <div>
            <h3 style={{ margin: 0 }}>Plug-and-play integration snippets</h3>
            <p className="muted" style={{ margin: '4px 0 0' }}>
              Connect any external app (Next.js, Hostinger PHP, or cURL) using one Base URL and one scoped <span className="mono">x-api-key</span> header.
            </p>
          </div>
          <div className="spacer" />
          <div className="row">
            <button
              type="button"
              className={snippetTab === 'curl' ? '' : 'secondary'}
              onClick={() => setSnippetTab('curl')}
            >
              cURL
            </button>
            <button
              type="button"
              className={snippetTab === 'node' ? '' : 'secondary'}
              onClick={() => setSnippetTab('node')}
            >
              Node.js / Next.js
            </button>
            <button
              type="button"
              className={snippetTab === 'php' ? '' : 'secondary'}
              onClick={() => setSnippetTab('php')}
            >
              PHP (Hostinger)
            </button>
            <button type="button" className="secondary" onClick={() => void copySnippet()}>
              {copied ? 'Copied!' : 'Copy'}
            </button>
          </div>
        </div>
        <pre
          className="mono"
          style={{
            margin: 0,
            padding: 14,
            overflowX: 'auto',
            borderRadius: 8,
            background: 'rgba(0,0,0,0.28)',
            border: '1px solid rgba(255,255,255,0.1)',
            fontSize: 12.5,
            lineHeight: 1.5,
          }}
        >
          {snippets[snippetTab]}
        </pre>
      </div>
    </>
  );
}
