'use client';

import { Suspense, useEffect, useState } from 'react';
import { useSearchParams } from 'next/navigation';
import Link from 'next/link';
import { apiGet, apiPost } from '@/lib/api';
import { downloadCsv } from '@/lib/csv';
import { ErrorBox, formatTime, statusBadge } from '@/lib/ui';

function HistoryInner() {
  const params = useSearchParams();
  const [rows, setRows] = useState<any[]>([]);
  const [status, setStatus] = useState(params.get('status') ?? '');
  const [search, setSearch] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [notice, setNotice] = useState<string | null>(null);

  async function load() {
    try {
      const qs = new URLSearchParams({ take: '100' });
      if (status) qs.set('status', status);
      if (search) qs.set('search', search);
      if (params.get('campaignId')) qs.set('campaignId', params.get('campaignId') as string);
      setRows(await apiGet<any[]>(`/v1/messages?${qs.toString()}`));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load history');
    }
  }

  useEffect(() => { void load(); }, [status]);

  async function cancelSelected() {
    try {
      const res = await apiPost<{ cancelled: number }>('/v1/messages/cancel', { ids: [...selected] });
      setNotice(`Cancelled ${res.cancelled} queued message(s).`);
      setSelected(new Set());
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cancel failed');
    }
  }

  function exportCsv() {
    const stamp = new Date().toISOString().slice(0, 10);
    downloadCsv(
      `alo-message-history-${stamp}.csv`,
      ['ID', 'To', 'Body', 'Status', 'Device', 'Segments', 'CreatedAt', 'SubmittedAt', 'SentAt', 'DeliveredAt', 'FailedAt', 'ErrorCode', 'ErrorMessage'],
      rows.map((m) => [
        m.id,
        m.to,
        m.body,
        m.status,
        m.device?.name ?? m.assignedDeviceId ?? '',
        m.segmentCount,
        m.createdAt ?? '',
        m.submittedAt ?? '',
        m.sentAt ?? '',
        m.deliveredAt ?? '',
        m.failedAt ?? '',
        m.errorCode ?? '',
        m.errorMessage ?? '',
      ]),
    );
  }

  return (
    <>
      <h2>Message history</h2>
      <ErrorBox error={error} />
      {notice && <div className="success">{notice}</div>}
      <div className="card">
        <div className="row">
          <select value={status} onChange={(e) => setStatus(e.target.value)} style={{ width: 200 }}>
            <option value="">All statuses</option>
            {['ACCEPTED', 'QUEUED', 'ASSIGNED', 'SENDING', 'SENT', 'DELIVERED', 'UNKNOWN', 'FAILED'].map((s) => (
              <option key={s} value={s}>{s}</option>
            ))}
          </select>
          <input
            placeholder="Search number or body…"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') void load(); }}
            style={{ width: 240 }}
          />
          <button className="secondary" onClick={() => void load()}>Refresh</button>
          <button className="secondary" disabled={rows.length === 0} onClick={exportCsv}>Export CSV</button>
          <div className="spacer" />
          <button className="danger" disabled={selected.size === 0} onClick={() => void cancelSelected()}>
            Cancel selected queued ({selected.size})
          </button>
          <Link className="btn" href="/dashboard/messages/new">Send SMS</Link>
        </div>
      </div>
      <div className="card">
        {rows.length === 0 ? (
          <p className="muted">No messages match. Sent messages will appear here with live delivery status.</p>
        ) : (
          <table>
            <thead><tr><th></th><th>To</th><th>Body</th><th>Status</th><th>Device</th><th>Segments</th><th>Created</th><th>Error</th></tr></thead>
            <tbody>
              {rows.map((m) => (
                <tr key={m.id}>
                  <td>
                    {(m.status === 'QUEUED' || m.status === 'ACCEPTED') && (
                      <input
                        type="checkbox"
                        style={{ width: 'auto' }}
                        checked={selected.has(m.id)}
                        onChange={(e) => {
                          setSelected((prev) => {
                            const next = new Set(prev);
                            if (e.target.checked) next.add(m.id); else next.delete(m.id);
                            return next;
                          });
                        }}
                      />
                    )}
                  </td>
                  <td className="mono">{m.to}</td>
                  <td>{m.body}</td>
                  <td>{statusBadge(m.status)}</td>
                  <td className="muted">{m.device?.name ?? m.assignedDeviceId ?? '—'}</td>
                  <td>{m.segmentCount}</td>
                  <td>{formatTime(m.createdAt)}</td>
                  <td className="muted">{m.errorCode ? `${m.errorCode}${m.errorMessage ? `: ${m.errorMessage}` : ''}` : '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}

export default function MessagesPage() {
  return (
    <Suspense fallback={<p className="muted">Loading…</p>}>
      <HistoryInner />
    </Suspense>
  );
}
