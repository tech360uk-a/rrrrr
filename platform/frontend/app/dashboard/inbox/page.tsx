'use client';

import { useEffect, useState } from 'react';
import { apiGet } from '@/lib/api';
import { downloadCsv } from '@/lib/csv';
import { ErrorBox, formatTime, statusBadge } from '@/lib/ui';

export default function InboxPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);

  function load() {
    apiGet<any[]>('/v1/inbound?take=100')
      .then((data) => {
        setRows(data);
        setError(null);
      })
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load inbox'));
  }

  useEffect(() => { load(); }, []);

  function exportCsv() {
    const stamp = new Date().toISOString().slice(0, 10);
    downloadCsv(
      `alo-inbound-inbox-${stamp}.csv`,
      ['ID', 'MessageID', 'From', 'Body', 'Classification', 'Device', 'SlotIndex', 'ReceivedAt'],
      rows.map((m) => [
        m.id,
        m.messageId ?? '',
        m.from,
        m.body,
        m.classification,
        m.device?.name ?? m.deviceId ?? '',
        m.slotIndex ?? '',
        m.receivedAt ?? '',
      ]),
    );
  }

  return (
    <>
      <h2>Incoming SMS</h2>
      <p className="muted">Messages received by your paired devices and forwarded automatically. STOP replies create suppressions immediately.</p>
      <ErrorBox error={error} />
      <div className="card">
        <div className="row">
          <button className="secondary" onClick={load}>Refresh</button>
          <button className="secondary" disabled={rows.length === 0} onClick={exportCsv}>Export CSV</button>
          <div className="spacer" />
          <span className="muted">{rows.length} message(s)</span>
        </div>
      </div>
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
