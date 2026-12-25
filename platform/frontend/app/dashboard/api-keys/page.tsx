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
    </>
  );
}
