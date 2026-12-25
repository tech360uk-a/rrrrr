'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPatch, getOrgId } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime } from '@/lib/ui';

export default function AdminUsersPage() {
  const [rows, setRows] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  void getOrgId;

  async function load() {
    try {
      setRows(await apiGet<any[]>('/v1/admin/users?take=200'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load');
    }
  }

  useEffect(() => { void load(); }, []);

  async function toggle(u: any) {
    setError(null); setSuccess(null);
    try {
      await apiPatch(`/v1/admin/users/${u.id}`, { isActive: !u.isActive });
      setSuccess(u.isActive ? 'User deactivated.' : 'User reactivated.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed');
    }
  }

  return (
    <>
      <h2>Users</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <div className="card">
        {rows.length === 0 ? <p className="muted">No users.</p> : (
          <table>
            <thead><tr><th>Email</th><th>Name</th><th>Platform role</th><th>Organizations</th><th>Active</th><th>Last login</th><th></th></tr></thead>
            <tbody>
              {rows.map((u) => (
                <tr key={u.id}>
                  <td>{u.email}</td>
                  <td>{u.name ?? '—'}</td>
                  <td>{u.role}</td>
                  <td>{u._count?.memberships ?? 0}</td>
                  <td>{u.isActive ? 'Yes' : 'No'}</td>
                  <td>{formatTime(u.lastLoginAt)}</td>
                  <td><button className="secondary" onClick={() => void toggle(u)}>{u.isActive ? 'Deactivate' : 'Activate'}</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
