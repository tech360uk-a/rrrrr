'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime, statusBadge } from '@/lib/ui';

export default function AdminOwnerContactsPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [phone, setPhone] = useState('');
  const [label, setLabel] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);

  async function load() {
    try {
      setRows(await apiGet<any[]>('/v1/admin/owner-contacts'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load');
    }
  }

  useEffect(() => { void load(); }, []);

  async function add(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/admin/owner-contacts', { phone, label: label || undefined });
      setPhone(''); setLabel('');
      setSuccess('Owner contact recorded as PENDING_VERIFICATION. Full numbers are never displayed — only the last two digits.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    }
  }

  async function verify(id: string) {
    setBusyId(id); setError(null); setSuccess(null);
    try {
      await apiPost(`/v1/admin/owner-contacts/${id}/verify`, { note: 'Verified out-of-band by Super Admin' });
      setSuccess('Owner contact marked VERIFIED by explicit Super Admin action.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    } finally {
      setBusyId(null);
    }
  }

  return (
    <>
      <h2>Owner contacts</h2>
      <p className="muted">
        Bootstrap contacts are stored as hashes (only the last 2 digits are shown). They start as
        PENDING_VERIFICATION and are <strong>never</strong> auto-verified or granted admin rights.
        Verify only after completing the procedure in docs/OWNER_VERIFICATION_PROCEDURE.md.
      </p>
      <ErrorBox error={error} />
      <SuccessBox message={success} />

      <form className="card" onSubmit={add}>
        <label htmlFor="ophone">Phone (E.164)</label>
        <input id="ophone" required value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+880…" />
        <label htmlFor="olabel">Label</label>
        <input id="olabel" value={label} onChange={(e) => setLabel(e.target.value)} />
        <div style={{ marginTop: 12 }}><button type="submit">Add as PENDING_VERIFICATION</button></div>
      </form>

      <div className="card">
        {rows.length === 0 ? <p className="muted">No owner contacts bootstrapped.</p> : (
          <table>
            <thead><tr><th>Number (masked)</th><th>Label</th><th>Status</th><th>Verified at</th><th></th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td className="mono">+•••{r.phoneLast2}</td>
                  <td>{r.label ?? '—'}</td>
                  <td>{statusBadge(r.status)}</td>
                  <td>{formatTime(r.verifiedAt)}</td>
                  <td>
                    {r.status === 'PENDING_VERIFICATION' && (
                      <button disabled={busyId === r.id} onClick={() => void verify(r.id)}>Mark verified</button>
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
