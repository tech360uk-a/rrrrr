'use client';

import { useEffect, useState } from 'react';
import { apiGet } from '@/lib/api';
import { ErrorBox } from '@/lib/ui';

export default function UsagePage() {
  const [usage, setUsage] = useState<any>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    apiGet<any>('/v1/usage')
      .then(setUsage)
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load usage'));
  }, []);

  const pct = usage ? Math.min(100, Math.round((usage.smsCount / Math.max(usage.monthlyQuota, 1)) * 100)) : 0;

  return (
    <>
      <h2>Usage & plan</h2>
      <ErrorBox error={error} />
      <div className="grid">
        <div className="card"><div className="muted">Plan</div><div className="stat">{usage?.plan ?? '—'}</div></div>
        <div className="card"><div className="muted">SMS this month</div><div className="stat">{usage?.smsCount ?? '—'}</div><div className="muted">of {usage?.monthlyQuota ?? '—'} included</div></div>
        <div className="card"><div className="muted">Remaining</div><div className="stat">{usage?.monthlyQuotaRemaining ?? '—'}</div></div>
        <div className="card"><div className="muted">OTP this month</div><div className="stat">{usage?.otpCount ?? '—'}</div></div>
        <div className="card"><div className="muted">Email this month</div><div className="stat">{usage?.emailCount ?? '—'}</div></div>
        <div className="card"><div className="muted">API requests (all time)</div><div className="stat">{usage?.apiRequests ?? '—'}</div></div>
      </div>
      <div className="card">
        <h3>Monthly SMS quota</h3>
        <div style={{ height: 12, background: 'var(--panel-2)', borderRadius: 999, overflow: 'hidden' }}>
          <div style={{ width: `${pct}%`, height: '100%', background: pct > 90 ? 'var(--danger)' : 'var(--accent)' }} />
        </div>
        <p className="muted">{pct}% used. Sends are rejected with 403 once the plan quota is reached — no silent overage.</p>
      </div>
    </>
  );
}
