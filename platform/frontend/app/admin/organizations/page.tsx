'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPatch } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime } from '@/lib/ui';

export default function AdminOrganizationsPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  async function load() {
    try {
      setRows(await apiGet<any[]>('/v1/admin/organizations?take=200'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load');
    }
  }

  useEffect(() => { void load(); }, []);

  async function toggle(org: any) {
    setError(null); setSuccess(null);
    try {
      await apiPatch(`/v1/admin/organizations/${org.id}`, { isActive: !org.isActive });
      setSuccess(org.isActive ? 'Organization suspended.' : 'Organization reactivated.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    }
  }

  return (
    <>
      <h2>Organizations</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <div className="card">
        {rows.length === 0 ? <p className="muted">No organizations.</p> : (
          <table>
            <thead><tr><th>Name</th><th>Plan</th><th>Members</th><th>Devices</th><th>Messages</th><th>Active</th><th>Created</th><th></th></tr></thead>
            <tbody>
              {rows.map((o) => (
                <tr key={o.id}>
                  <td>{o.name}<div className="muted mono">{o.slug}</div></td>
                  <td>{o.plan?.name ?? '—'}</td>
                  <td>{o._count?.memberships ?? 0}</td>
                  <td>{o._count?.devices ?? 0}</td>
                  <td>{o._count?.messages ?? 0}</td>
                  <td>{o.isActive ? 'Yes' : 'No'}</td>
                  <td>{formatTime(o.createdAt)}</td>
                  <td><button className="secondary" onClick={() => void toggle(o)}>{o.isActive ? 'Suspend' : 'Activate'}</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
