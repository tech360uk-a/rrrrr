'use client';

import { useEffect, useState } from 'react';
import { useRouter } from 'next/navigation';
import { apiGet, apiPost, estimateSegments } from '@/lib/api';
import { ErrorBox, SuccessBox } from '@/lib/ui';

export default function SendSmsPage() {
  const router = useRouter();
  const [to, setTo] = useState('');
  const [body, setBody] = useState('');
  const [deviceId, setDeviceId] = useState('');
  const [devices, setDevices] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    apiGet<any[]>('/v1/devices')
      .then((d) => setDevices(d.filter((x) => x.status === 'ACTIVE')))
      .catch(() => setDevices([]));
  }, []);

  async function onSubmit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setSuccess(null);
    try {
      const created = await apiPost<any>('/v1/messages', {
        to,
        body,
        ...(deviceId ? { preferredDeviceId: deviceId } : {}),
      });
      setSuccess(`Message accepted (status: ${created.status}). It will be dispatched to ` +
        (created.assignedDeviceId ? 'the selected device.' : 'the next available online device.'));
      setBody('');
      setTo('');
      setTimeout(() => router.push('/dashboard/messages'), 1200);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Send failed');
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <h2>Send SMS</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <form className="card" onSubmit={onSubmit}>
        <label htmlFor="to">Recipient (E.164, e.g. +8801711000000)</label>
        <input id="to" required value={to} onChange={(e) => setTo(e.target.value)} placeholder="+880…" />
        <label htmlFor="device">Preferred device (optional)</label>
        <select id="device" value={deviceId} onChange={(e) => setDeviceId(e.target.value)}>
          <option value="">Any online device</option>
          {devices.map((d) => (
            <option key={d.id} value={d.id}>{d.name} ({d.id})</option>
          ))}
        </select>
        <label htmlFor="body">Message</label>
        <textarea id="body" required value={body} onChange={(e) => setBody(e.target.value)} />
        <p className="muted">Estimated segments: {estimateSegments(body)} · {body.length} characters</p>
        <button type="submit" disabled={busy}>{busy ? 'Sending…' : 'Send via gateway device'}</button>
        {devices.length === 0 && (
          <p className="muted" style={{ marginTop: 10 }}>
            No ACTIVE devices found. Pair the Android app first — messages stay QUEUED until a device comes online.
          </p>
        )}
      </form>
    </>
  );
}
