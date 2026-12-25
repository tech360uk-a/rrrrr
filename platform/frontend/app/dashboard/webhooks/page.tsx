'use client';

import { useEffect, useState } from 'react';
import { apiDelete, apiGet, apiPatch, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime } from '@/lib/ui';

const EVENTS = [
  'message.accepted', 'message.assigned', 'message.sending', 'message.sent',
  'message.delivered', 'message.unknown', 'message.failed', 'message.received',
  'device.online', 'device.offline', 'campaign.completed', 'otp.verified',
];

export default function WebhooksPage() {
  const [hooks, setHooks] = useState<any[]>([]);
  const [name, setName] = useState('');
  const [url, setUrl] = useState('');
  const [events, setEvents] = useState<string[]>(['message.sent', 'message.delivered', 'message.failed']);
  const [error, setError] = useState<string | null>(null);
  const [secretOnce, setSecretOnce] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [deliveries, setDeliveries] = useState<Record<string, any[]>>({});

  async function load() {
    try {
      setHooks(await apiGet<any[]>('/v1/webhooks'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load webhooks');
    }
  }

  useEffect(() => { void load(); }, []);

  function toggleEvent(e: string) {
    setEvents((prev) => (prev.includes(e) ? prev.filter((x) => x !== e) : [...prev, e]));
  }

  async function create(ev: React.FormEvent) {
    ev.preventDefault();
    setError(null); setSecretOnce(null); setNotice(null);
    try {
      const res = await apiPost<any>('/v1/webhooks', { name, url, events });
      setSecretOnce(res.secret);
      setName(''); setUrl('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Create failed');
    }
  }

  async function toggleActive(h: any) {
    setError(null);
    try {
      await apiPatch(`/v1/webhooks/${h.id}`, { isActive: !h.isActive });
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Update failed');
    }
  }

  async function remove(id: string) {
    setError(null);
    try {
      await apiDelete(`/v1/webhooks/${id}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Delete failed');
    }
  }

  async function viewDeliveries(id: string) {
    try {
      const rows = await apiGet<any[]>(`/v1/webhooks/${id}/deliveries`);
      setDeliveries((prev) => ({ ...prev, [id]: rows }));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load deliveries');
    }
  }

  return (
    <>
      <h2>Webhooks</h2>
      <p className="muted">
        HTTPS endpoints notified on message events. Each delivery is HMAC-SHA256 signed
        (<span className="mono">x-alo-signature: sha256=…</span>) with the secret shown once at creation.
        Transport failures and 5xx responses retry up to 3 attempts; every attempt is recorded.
      </p>
      <ErrorBox error={error} />
      {secretOnce && (
        <div className="success">
          <strong>Signing secret (shown once):</strong>
          <div className="mono" style={{ marginTop: 6 }}>{secretOnce}</div>
        </div>
      )}
      <SuccessBox message={notice} />

      <form className="card" onSubmit={create}>
        <label htmlFor="wname">Name</label>
        <input id="wname" required value={name} onChange={(e) => setName(e.target.value)} />
        <label htmlFor="wurl">Endpoint URL (HTTPS only)</label>
        <input id="wurl" required type="url" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://your-server.example/hooks/alo" />
        <label>Events</label>
        <div className="row">
          {EVENTS.map((ev) => (
            <label key={ev} style={{ display: 'flex', gap: 6, alignItems: 'center', margin: 0, color: 'var(--text)' }}>
              <input type="checkbox" style={{ width: 'auto' }} checked={events.includes(ev)} onChange={() => toggleEvent(ev)} />
              <span className="mono">{ev}</span>
            </label>
          ))}
        </div>
        <div style={{ marginTop: 12 }}><button type="submit">Create webhook</button></div>
      </form>

      <div className="card">
        {hooks.length === 0 ? <p className="muted">No webhooks yet.</p> : (
          <table>
            <thead><tr><th>Name</th><th>URL</th><th>Events</th><th>Active</th><th>Deliveries</th><th>Actions</th></tr></thead>
            <tbody>
              {hooks.map((h) => (
                <tr key={h.id}>
                  <td>{h.name}</td>
                  <td className="mono">{h.url}</td>
                  <td className="mono">{(h.events ?? []).join(', ')}</td>
                  <td>{h.isActive ? 'Yes' : 'No'}</td>
                  <td>
                    {h._count?.deliveries ?? 0}
                    <div style={{ marginTop: 6 }}>
                      <button className="secondary" onClick={() => void viewDeliveries(h.id)}>View attempts</button>
                    </div>
                    {(deliveries[h.id] ?? []).slice(0, 5).map((d: any) => (
                      <div key={d.id} className="muted">
                        #{d.attempt} {d.eventType} → {d.httpStatus ?? 'transport error'} · {formatTime(d.attemptedAt)}
                      </div>
                    ))}
                  </td>
                  <td>
                    <span className="row">
                      <button className="secondary" onClick={() => void toggleActive(h)}>{h.isActive ? 'Disable' : 'Enable'}</button>
                      <button className="danger" onClick={() => void remove(h.id)}>Delete</button>
                    </span>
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
