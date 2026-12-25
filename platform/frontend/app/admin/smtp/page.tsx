'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPatch } from '@/lib/api';
import { ErrorBox, SuccessBox } from '@/lib/ui';

export default function AdminSmtpPage() {
  const [settings, setSettings] = useState<any>(null);
  const [integrations, setIntegrations] = useState<any>(null);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [host, setHost] = useState('');
  const [port, setPort] = useState(587);
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [clearPassword, setClearPassword] = useState(false);
  const [fromEmail, setFromEmail] = useState('');
  const [fromName, setFromName] = useState('');
  const [useTls, setUseTls] = useState(true);

  const [bridgeUrl, setBridgeUrl] = useState('');
  const [bridgeKey, setBridgeKey] = useState('');

  async function load() {
    try {
      const [s, i] = await Promise.all([
        apiGet<any>('/v1/admin/smtp-settings'),
        apiGet<any>('/v1/admin/integrations'),
      ]);
      setSettings(s); setIntegrations(i);
      setHost(s.host ?? ''); setPort(s.port ?? 587); setUsername(s.username ?? '');
      setFromEmail(s.fromEmail ?? ''); setFromName(s.fromName ?? ''); setUseTls(!!s.useTls);
      setBridgeUrl(i.whatsappBridgeUrl ?? '');
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load settings');
    }
  }

  useEffect(() => { void load(); }, []);

  async function saveSmtp(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPatch('/v1/admin/smtp-settings', {
        host, port, username, fromEmail, fromName, useTls,
        ...(clearPassword ? { clearPassword: true } : password ? { password } : {}),
      });
      setPassword(''); setClearPassword(false);
      setSuccess('SMTP settings saved (password stored encrypted, never displayed).');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save failed');
    }
  }

  async function saveIntegrations(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPatch('/v1/admin/integrations', {
        whatsappBridgeUrl: bridgeUrl,
        ...(bridgeKey ? { whatsappApiKey: bridgeKey } : {}),
      });
      setBridgeKey('');
      setSuccess('Integration settings saved.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save failed');
    }
  }

  return (
    <>
      <h2>SMTP & integrations</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />

      <form className="card" onSubmit={saveSmtp}>
        <h3>Email delivery (SMTP)</h3>
        <p className="muted">
          Configured password: <strong>{settings?.hasPassword ? 'set (hidden)' : 'not set'}</strong>. Leave blank to keep the current one.
        </p>
        <div className="row">
          <div style={{ flex: 2, minWidth: 180 }}>
            <label htmlFor="shost">SMTP host</label>
            <input id="shost" value={host} onChange={(e) => setHost(e.target.value)} placeholder="smtp.example.com" />
          </div>
          <div style={{ flex: 1, minWidth: 100 }}>
            <label htmlFor="sport">Port</label>
            <input id="sport" type="number" value={port} onChange={(e) => setPort(Number(e.target.value))} />
          </div>
          <div style={{ flex: 1, minWidth: 140 }}>
            <label htmlFor="suser">Username</label>
            <input id="suser" value={username} onChange={(e) => setUsername(e.target.value)} />
          </div>
          <div style={{ flex: 1, minWidth: 140 }}>
            <label htmlFor="spass">New password</label>
            <input id="spass" type="password" value={password} onChange={(e) => setPassword(e.target.value)} />
          </div>
        </div>
        <div className="row">
          <div style={{ flex: 1, minWidth: 180 }}>
            <label htmlFor="sfrom">From email</label>
            <input id="sfrom" type="email" value={fromEmail} onChange={(e) => setFromEmail(e.target.value)} />
          </div>
          <div style={{ flex: 1, minWidth: 180 }}>
            <label htmlFor="sfromname">From name</label>
            <input id="sfromname" value={fromName} onChange={(e) => setFromName(e.target.value)} />
          </div>
          <label style={{ display: 'flex', gap: 8, alignItems: 'center', marginTop: 22, color: 'var(--text)' }}>
            <input type="checkbox" style={{ width: 'auto' }} checked={useTls} onChange={(e) => setUseTls(e.target.checked)} />
            Require TLS (certificate verification on)
          </label>
        </div>
        <label style={{ display: 'flex', gap: 8, alignItems: 'center', color: 'var(--text)' }}>
          <input type="checkbox" style={{ width: 'auto' }} checked={clearPassword} onChange={(e) => setClearPassword(e.target.checked)} />
          Clear stored SMTP password
        </label>
        <div style={{ marginTop: 12 }}><button type="submit">Save SMTP settings</button></div>
      </form>

      <form className="card" onSubmit={saveIntegrations}>
        <h3>Optional integrations</h3>
        <p className="muted">
          WhatsApp bridge configured: <strong>{integrations?.hasWhatsappApiKey ? 'key set (hidden)' : 'no key'}</strong>.
          The platform core does not depend on any external ALO Labs service.
        </p>
        <label htmlFor="wurl">WhatsApp bridge URL (HTTPS)</label>
        <input id="wurl" value={bridgeUrl} onChange={(e) => setBridgeUrl(e.target.value)} placeholder="https://bridge.example.com" />
        <label htmlFor="wkey">WhatsApp bridge API key</label>
        <input id="wkey" type="password" value={bridgeKey} onChange={(e) => setBridgeKey(e.target.value)} />
        <div style={{ marginTop: 12 }}><button type="submit">Save integrations</button></div>
      </form>
    </>
  );
}
