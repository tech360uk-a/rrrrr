import { escapeHtml } from './security.mjs';

export function renderDashboardHtml({ title, mode }) {
  const safeTitle = escapeHtml(title);
  const isAdmin = mode === 'admin';
  const heading = isAdmin ? 'ALO Gateway Super Admin' : 'ALO Gateway Customer Dashboard';
  const subtitle = isAdmin
    ? 'Protected platform oversight, owner contact verification, security & immutable audit logs'
    : 'Independent SMS Gateway • Cloud API Keys • QR Device Pairing • Campaigns & Suppression';

  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>${safeTitle}</title>
  <style>
    :root { color-scheme: dark; --bg: #0b1018; --card: #121a26; --border: #243247; --fg: #e2e8f0; --muted: #94a3b8; --accent: #22d3ee; --ok: #10b981; --warn: #f59e0b; --err: #f43f5e; }
    * { box-sizing: border-box; }
    body { margin: 0; font-family: system-ui, -apple-system, sans-serif; background: var(--bg); color: var(--fg); line-height: 1.45; }
    header { padding: 20px 24px; border-bottom: 1px solid var(--border); display: flex; justify-content: space-between; align-items: center; gap: 16px; flex-wrap: wrap; }
    main { max-width: 1120px; margin: 0 auto; padding: 24px; display: grid; gap: 16px; }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 16px; }
    .card { background: var(--card); border: 1px solid var(--border); border-radius: 12px; padding: 18px; }
    h1 { margin: 0; font-size: 20px; }
    h2 { margin: 0 0 8px; font-size: 16px; }
    p { margin: 0 0 8px; color: var(--muted); font-size: 14px; }
    .badge { display: inline-block; padding: 4px 10px; border-radius: 999px; font-size: 12px; font-weight: 600; border: 1px solid var(--border); color: var(--warn); }
    code { font-family: ui-monospace, monospace; background: #0f172a; padding: 2px 6px; border-radius: 4px; color: var(--accent); font-size: 13px; }
    table { width: 100%; border-collapse: collapse; font-size: 13px; }
    th, td { padding: 8px 10px; border-bottom: 1px solid var(--border); text-align: left; }
    th { color: var(--muted); font-weight: 600; }
  </style>
</head>
<body>
  <header>
    <div>
      <h1>${escapeHtml(heading)}</h1>
      <p>${escapeHtml(subtitle)}</p>
    </div>
    <span class="badge">LIVE API • NO MOCK DATA</span>
  </header>
  <main>
    <section class="grid">
      <div class="card">
        <h2>Authentication</h2>
        <p>Use <code>Authorization: Bearer &lt;token&gt;</code> obtained from <code>POST /api/v1/auth/login</code> or a scoped Cloud API key from <code>POST /api/v1/api-keys</code>. Session tokens are never persisted in localStorage.</p>
      </div>
      <div class="card">
        <h2>Release Artifact Policy</h2>
        <p>Query <code>GET /api/v1/releases/latest</code> for signed production APK metadata. Debug builds are rejected from production distribution.</p>
      </div>
      <div class="card">
        <h2>Owner Verification Gate</h2>
        <p>Initial owner contacts remain <code>PENDING_VERIFICATION</code> until independent OTP verification completes. Phone numbers alone never grant Super Admin access.</p>
      </div>
    </section>
    <section class="card">
      <h2>${isAdmin ? 'Super Admin REST Endpoints' : 'Customer & CRM REST Endpoints'}</h2>
      <table>
        <thead><tr><th>Method</th><th>Endpoint</th><th>Purpose</th></tr></thead>
        <tbody>
          ${isAdmin ? `
          <tr><td>POST</td><td><code>/api/v1/admin/bootstrap-claim</code></td><td>One-time Super Admin claim when env passcode is unset</td></tr>
          <tr><td>GET</td><td><code>/api/v1/admin/owner-contacts</code></td><td>List masked owner contact verification & authorization states</td></tr>
          <tr><td>POST</td><td><code>/api/v1/admin/owner-contacts/:id/otp/issue</code></td><td>Issue SHA-256 hashed OTP challenge (never logged)</td></tr>
          <tr><td>POST</td><td><code>/api/v1/admin/owner-contacts/:id/otp/verify</code></td><td>Verify OTP independently with bounded retry count</td></tr>
          <tr><td>POST</td><td><code>/api/v1/admin/owner-contacts/:id/authorize-admin</code></td><td>Explicit owner authorization step after verification</td></tr>
          <tr><td>GET</td><td><code>/api/v1/admin/audit-logs</code></td><td>Read immutable append-only audit stream</td></tr>
          ` : `
          <tr><td>POST</td><td><code>/api/v1/auth/register</code></td><td>Register customer & isolated organization</td></tr>
          <tr><td>POST</td><td><code>/api/v1/api-keys</code></td><td>Generate SHA-256 hashed Cloud API key (one-time plaintext)</td></tr>
          <tr><td>POST</td><td><code>/api/v1/pairing-sessions</code></td><td>Create short-lived single-use QR pairing token</td></tr>
          <tr><td>POST</td><td><code>/api/v1/pairing-sessions/claim</code></td><td>Android claims QR session & receives device credential</td></tr>
          <tr><td>POST</td><td><code>/api/v1/messages/send</code></td><td>Send SMS with <code>Idempotency-Key</code> & suppression check</td></tr>
          <tr><td>POST</td><td><code>/api/v1/jobs/claim</code></td><td>Atomic outbound SMS job claim for connected device</td></tr>
          <tr><td>POST</td><td><code>/api/v1/inbound</code></td><td>Sync incoming SMS & enforce STOP/START/HELP</td></tr>
          <tr><td>POST</td><td><code>/api/v1/campaigns</code></td><td>Create/launch consented marketing campaigns</td></tr>
          <tr><td>POST</td><td><code>/api/v1/webhooks</code></td><td>Register HTTPS HMAC-SHA256 webhook (SSRF-filtered)</td></tr>
          <tr><td>GET</td><td><code>/api/v1/analytics</code></td><td>Real-time org message, suppression & device counts</td></tr>
          `}
        </tbody>
      </table>
    </section>
  </main>
</body>
</html>`;
}
