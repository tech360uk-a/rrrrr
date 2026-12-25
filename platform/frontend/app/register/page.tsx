'use client';

import { useState } from 'react';
import { useRouter } from 'next/navigation';
import Link from 'next/link';
import { apiPost, setSession } from '@/lib/api';
import { ErrorBox } from '@/lib/ui';

export default function RegisterPage() {
  const router = useRouter();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [name, setName] = useState('');
  const [organizationName, setOrganizationName] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await apiPost<{
        accessToken: string;
        refreshToken: string;
        organization: { id: string };
      }>('/v1/auth/register', { email, password, name, organizationName });
      setSession(res.accessToken, res.refreshToken, res.organization.id);
      router.push('/dashboard');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Registration failed');
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="center-wrap">
      <form className="card auth-card" onSubmit={onSubmit}>
        <h2>Create your workspace</h2>
        <p className="muted">Registration creates your user account and a personal organization on the FREE plan.</p>
        <ErrorBox error={error} />
        <label htmlFor="org">Organization name</label>
        <input id="org" value={organizationName} onChange={(e) => setOrganizationName(e.target.value)} placeholder="My Company" />
        <label htmlFor="name">Your name</label>
        <input id="name" value={name} onChange={(e) => setName(e.target.value)} />
        <label htmlFor="email">Email</label>
        <input id="email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
        <label htmlFor="password">Password (min. 10 characters)</label>
        <input id="password" type="password" required minLength={10} value={password} onChange={(e) => setPassword(e.target.value)} />
        <div style={{ marginTop: 16 }}>
          <button type="submit" disabled={busy} style={{ width: '100%' }}>
            {busy ? 'Creating…' : 'Create account'}
          </button>
        </div>
        <p className="muted" style={{ marginTop: 12 }}>
          Already registered? <Link href="/login">Sign in</Link>
        </p>
      </form>
    </div>
  );
}
