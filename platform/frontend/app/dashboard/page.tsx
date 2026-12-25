'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { apiGet } from '@/lib/api';
import { ErrorBox } from '@/lib/ui';

interface Usage {
  smsCount: number; emailCount: number; otpCount: number; apiRequests: number;
  monthlyQuotaRemaining: number; monthlyQuota: number; plan: string;
}

export default function OverviewPage() {
  const [usage, setUsage] = useState<Usage | null>(null);
  const [stats, setStats] = useState<Array<{ status: string; _count: { _all: number } }>>([]);
  const [devices, setDevices] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    (async () => {
      try {
        const [u, s, d] = await Promise.all([
          apiGet<Usage>('/v1/usage'),
          apiGet<any[]>('/v1/messages/stats'),
          apiGet<any[]>('/v1/devices'),
        ]);
        setUsage(u); setStats(s); setDevices(d);
      } catch (err) {
        setError(err instanceof Error ? err.message : 'Failed to load overview');
      }
    })();
  }, []);

  const byStatus = new Map<string, number>();
  for (const row of stats) byStatus.set(row.status, row._count?._all ?? 0);
  const online = devices.filter((d) => d.status === 'ACTIVE').length;

  return (
    <>
      <h2>Overview</h2>
      <ErrorBox error={error} />
      <div className="grid">
        <div className="card"><div className="muted">Plan</div><div className="stat">{usage?.plan ?? '—'}</div></div>
        <div className="card"><div className="muted">SMS this month</div><div className="stat">{usage ? `${usage.smsCount} / ${usage.monthlyQuota}` : '—'}</div></div>
        <div className="card"><div className="muted">Quota remaining</div><div className="stat">{usage?.monthlyQuotaRemaining ?? '—'}</div></div>
        <div className="card"><div className="muted">Active devices</div><div className="stat">{devices.length ? `${online} / ${devices.length}` : '0'}</div></div>
      </div>

      <div className="card">
        <h3>Message pipeline</h3>
        <p className="muted">
          Accepted → Queued → Assigned → Sending → Sent → Delivered (confirmed) ·
          Unknown = delivery unconfirmed (never auto-resent blindly) · Failed
        </p>
        <table>
          <thead><tr><th>Status</th><th>Count</th></tr></thead>
          <tbody>
            {['ACCEPTED', 'QUEUED', 'ASSIGNED', 'SENDING', 'SENT', 'DELIVERED', 'UNKNOWN', 'FAILED'].map((s) => (
              <tr key={s}><td>{s}</td><td>{byStatus.get(s) ?? 0}</td></tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="card">
        <h3>Quick actions</h3>
        <div className="row">
          <Link className="btn" href="/dashboard/messages/new">Send SMS</Link>
          <Link className="btn" href="/dashboard/pair">Pair a device</Link>
          <Link className="btn" href="/dashboard/campaigns">New campaign</Link>
          <Link className="btn" href="/dashboard/api-keys">Create API key</Link>
        </div>
        {devices.length === 0 && (
          <p className="muted" style={{ marginTop: 12 }}>
            No devices yet. Install the ALO Gateway Android app and pair it with a QR code to start sending real SMS from a physical SIM.
          </p>
        )}
      </div>
    </>
  );
}
