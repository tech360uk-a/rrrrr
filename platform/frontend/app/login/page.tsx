'use client';

import { useState } from 'react';
import { useRouter } from 'next/navigation';
import Link from 'next/link';
import { apiGet, apiPost, setOrgId, setSession, type MeResponse } from '@/lib/api';
import { ErrorBox } from '@/lib/ui';

export default function LoginPage() {
  const router = useRouter();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await apiPost<{ accessToken: string; refreshToken: string }>('/v1/auth/login', {
        email, password,
      });
      setSession(res.accessToken, res.refreshToken);
      try {
        const me = await apiGet<MeResponse>('/v1/auth/me');
        if (me.organizations?.length === 1) setOrgId(me.organizations[0].id);
      } catch {
        // Dashboard resolves the sole organization server-side.
      }
      router.push('/dashboard');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Login failed');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="center-wrap">
      <form className="card auth-card" onSubmit={onSubmit}>
        <h2>ALO Gateway</h2>
        <p className="muted">Sign in to your organization workspace.</p>
        <ErrorBox error={error} />
        <label htmlFor="email">Email</label>
        <input id="email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
        <label htmlFor="password">Password</label>
        <input id="password" type="password" required value={password} onChange={(e) => setPassword(e.target.value)} />
        <div style={{ marginTop: 16 }}>
          <button type="submit" disabled={busy} style={{ width: '100%' }}>
            {busy ? 'Signing in…' : 'Sign in'}
          </button>
        </div>
        <p className="muted" style={{ marginTop: 12 }}>
          No account? <Link href="/register">Create one</Link>
        </p>
      </form>
    </div>
  );
}
