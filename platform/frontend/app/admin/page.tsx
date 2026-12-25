'use client';

import { useEffect, useState } from 'react';
import { apiGet } from '@/lib/api';
import { ErrorBox } from '@/lib/ui';

export default function AdminOverviewPage() {
  const [data, setData] = useState<any>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any>('/v1/admin/overview')
      .then(setData)
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load overview'));
  }, []);

  const devices = new Map<string, number>((data?.devicesByStatus ?? []).map((d: any) => [d.status, d._count?._all ?? 0]));
  const messages = new Map<string, number>((data?.messagesByStatus ?? []).map((d: any) => [d.status, d._count?._all ?? 0]));

  return (
    <>
      <h2>Platform overview</h2>
      <ErrorBox error={error} />
      <div className="grid">
        <div className="card"><div className="muted">Organizations</div><div className="stat">{data?.organizations ?? '—'}</div></div>
        <div className="card"><div className="muted">Users</div><div className="stat">{data?.users ?? '—'}</div></div>
        <div className="card"><div className="muted">Running campaigns</div><div className="stat">{data?.runningCampaigns ?? '—'}</div></div>
        <div className="card"><div className="muted">Owner contacts pending</div><div className="stat">{data?.pendingOwnerContacts ?? '—'}</div></div>
      </div>
      <div className="card">
        <h3>Devices by status</h3>
        <table><tbody>
          {['ACTIVE', 'SUSPENDED', 'REVOKED'].map((s) => (
            <tr key={s}><td>{s}</td><td>{devices.get(s) ?? 0}</td></tr>
          ))}
        </tbody></table>
      </div>
      <div className="card">
        <h3>Messages by status</h3>
        <table><tbody>
          {['ACCEPTED', 'QUEUED', 'ASSIGNED', 'SENDING', 'SENT', 'DELIVERED', 'UNKNOWN', 'FAILED'].map((s) => (
            <tr key={s}><td>{s}</td><td>{messages.get(s) ?? 0}</td></tr>
          ))}
        </tbody></table>
      </div>
    </>
  );
}
