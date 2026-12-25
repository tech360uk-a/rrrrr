'use client';

import { useEffect, useState } from 'react';
import { apiGet } from '@/lib/api';
import { ErrorBox, formatTime } from '@/lib/ui';

export default function AdminAuditLogsPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any[]>('/v1/admin/audit-logs?take=200')
      .then(setRows)
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load audit logs'));
  }, []);

  return (
    <>
      <h2>Audit logs (immutable)</h2>
      <p className="muted">Append-only record of security-relevant actions. Details are redacted (no secrets, OTP codes, or full phone numbers).</p>
      <ErrorBox error={error} />
      <div className="card">
        {rows.length === 0 ? <p className="muted">No audit events yet.</p> : (
          <table>
            <thead><tr><th>When</th><th>Actor</th><th>Action</th><th>Entity</th><th>Detail</th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td>{formatTime(r.createdAt)}</td>
                  <td>{r.actorType}</td>
                  <td className="mono">{r.action}</td>
                  <td className="muted">{r.entityType ?? '—'} {r.entityId ?? ''}</td>
                  <td className="muted">{r.detail ?? '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
