'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPatch } from '@/lib/api';
import { ErrorBox, formatTime } from '@/lib/ui';

export default function NotificationsPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);

  async function load() {
    try {
      setRows(await apiGet<any[]>('/v1/notifications'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load notifications');
    }
  }

  useEffect(() => { void load(); }, []);

  async function markRead(id: string) {
    try {
      await apiPatch(`/v1/notifications/${id}/read`, {});
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    }
  }

  return (
    <>
      <h2>Notifications</h2>
      <ErrorBox error={error} />
      <div className="card">
        {rows.length === 0 ? <p className="muted">No notifications.</p> : (
          <table>
            <thead><tr><th>Title</th><th>Detail</th><th>When</th><th>Read</th><th></th></tr></thead>
            <tbody>
              {rows.map((n) => (
                <tr key={n.id}>
                  <td>{n.title}</td>
                  <td className="muted">{n.body ?? '—'}</td>
                  <td>{formatTime(n.createdAt)}</td>
                  <td>{n.isRead ? 'Yes' : 'No'}</td>
                  <td>{!n.isRead && <button className="secondary" onClick={() => void markRead(n.id)}>Mark read</button>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
