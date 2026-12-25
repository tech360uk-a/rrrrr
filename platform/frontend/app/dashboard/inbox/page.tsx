'use client';

import { useEffect, useState } from 'react';
import { apiGet } from '@/lib/api';
import { ErrorBox, formatTime, statusBadge } from '@/lib/ui';

export default function InboxPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any[]>('/v1/inbound?take=100')
      .then(setRows)
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load inbox'));
  }, []);

  return (
    <>
      <h2>Incoming SMS</h2>
      <p className="muted">Messages received by your paired devices and forwarded automatically. STOP replies create suppressions immediately.</p>
      <ErrorBox error={error} />
      <div className="card">
        {rows.length === 0 ? (
          <p className="muted">No incoming messages yet.</p>
        ) : (
          <table>
            <thead><tr><th>From</th><th>Body</th><th>Type</th><th>Device</th><th>Received</th></tr></thead>
            <tbody>
              {rows.map((m) => (
                <tr key={m.id}>
                  <td className="mono">{m.from}</td>
                  <td>{m.body}</td>
                  <td>{statusBadge(m.classification)}</td>
                  <td className="muted">{m.device?.name ?? m.deviceId}</td>
                  <td>{formatTime(m.receivedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
