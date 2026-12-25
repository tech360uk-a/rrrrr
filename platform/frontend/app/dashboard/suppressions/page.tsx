'use client';

import { useEffect, useState } from 'react';
import { apiDelete, apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime } from '@/lib/ui';

export default function SuppressionsPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [phone, setPhone] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  async function load() {
    try {
      setRows(await apiGet<any[]>('/v1/suppressions?activeOnly=false'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load suppressions');
    }
  }

  useEffect(() => { void load(); }, []);

  async function add(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/suppressions', { phone, reason: 'MANUAL' });
      setPhone('');
      setSuccess('Number suppressed. Campaigns and direct sends to it will be blocked server-side.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    }
  }

  async function deactivate(id: string) {
    setError(null);
    try {
      await apiDelete(`/v1/suppressions/${id}`);
      setSuccess('Suppression deactivated.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    }
  }

  return (
    <>
      <h2>Suppressions (consent)</h2>
      <p className="muted">
        Numbers that replied STOP (or were added manually) are never sent campaigns or marketing SMS.
        This list is enforced on the server before every send.
      </p>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <form className="card" onSubmit={add}>
        <label htmlFor="sphone">Phone to suppress (E.164)</label>
        <input id="sphone" required value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+880…" />
        <div style={{ marginTop: 12 }}><button type="submit">Suppress number</button></div>
      </form>
      <div className="card">
        {rows.length === 0 ? <p className="muted">No suppressions recorded.</p> : (
          <table>
            <thead><tr><th>Recipient</th><th>Reason</th><th>Source</th><th>Active</th><th>Updated</th><th></th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td className="mono">{r.recipient}</td>
                  <td>{r.reason}</td>
                  <td>{r.source}</td>
                  <td>{r.isActive ? 'Yes' : 'No'}</td>
                  <td>{formatTime(r.updatedAt)}</td>
                  <td>{r.isActive && <button className="secondary" onClick={() => void deactivate(r.id)}>Deactivate</button>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
