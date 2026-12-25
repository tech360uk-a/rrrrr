'use client';

import { useEffect, useState } from 'react';
import { useRouter } from 'next/navigation';
import { ApiError, apiGet, clearSession, getToken, type MeResponse } from './api';

export function useMe(): { me: MeResponse | null; error: string | null; loading: boolean } {
  const [me, setMe] = useState<MeResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const router = useRouter();

  useEffect(() => {
    if (!getToken()) {
      router.replace('/login');
      return;
    }
    apiGet<MeResponse>('/v1/auth/me')
      .then(setMe)
      .catch((err) => {
        if (err instanceof ApiError && err.status === 401) {
          clearSession();
          router.replace('/login');
        } else {
          setError(err instanceof Error ? err.message : 'Failed to load profile');
        }
      })
      .finally(() => setLoading(false));
  }, [router]);

  return { me, error, loading };
}

export function statusBadge(status: string) {
  const s = status.toUpperCase();
  const cls = ['DELIVERED', 'SENT', 'ACTIVE', 'VERIFIED', 'COMPLETED', 'OPTED_IN'].includes(s)
    ? 'ok'
    : ['FAILED', 'REVOKED', 'OPTED_OUT'].includes(s)
      ? 'bad'
      : ['QUEUED', 'ACCEPTED', 'ASSIGNED', 'SENDING', 'PENDING_VERIFICATION', 'UNKNOWN', 'PAUSED', 'SCHEDULED'].includes(s)
        ? 'warn'
        : '';
  return <span className={`badge ${cls}`}>{status}</span>;
}

export function formatTime(value: string | number | null | undefined): string {
  if (value === null || value === undefined) return '—';
  const d = typeof value === 'number' ? new Date(value) : new Date(value);
  return Number.isNaN(d.getTime()) ? '—' : d.toLocaleString();
}

export function ErrorBox({ error }: { error: string | null }) {
  if (!error) return null;
  return <div className="error">{error}</div>;
}

export function SuccessBox({ message }: { message: string | null }) {
  if (!message) return null;
  return <div className="success">{message}</div>;
}
