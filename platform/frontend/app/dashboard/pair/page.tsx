'use client';

import { useEffect, useRef, useState } from 'react';
import QRCode from 'qrcode';
import { apiGet, apiPost, getOrgId } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime } from '@/lib/ui';

interface PairingResponse {
  id: string;
  pairingToken: string;
  expiresAt: string;
  expiresInSeconds: number;
}

export default function PairDevicePage() {
  const [label, setLabel] = useState('');
  const [pairing, setPairing] = useState<PairingResponse | null>(null);
  const [qrDataUrl, setQrDataUrl] = useState<string | null>(null);
  const [secondsLeft, setSecondsLeft] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [sessions, setSessions] = useState<any[]>([]);
  const [enrollToken, setEnrollToken] = useState<string | null>(null);
  const timerRef = useRef<ReturnType<typeof setInterval> | null>(null);

  async function loadSessions() {
    try {
      setSessions(await apiGet<any[]>('/v1/devices/pairing-sessions'));
    } catch {
      setSessions([]);
    }
  }

  useEffect(() => { void loadSessions(); }, []);

  useEffect(() => () => {
    if (timerRef.current) clearInterval(timerRef.current);
  }, []);

  async function createPairing() {
    setBusy(true);
    setError(null);
    setSuccess(null);
    setQrDataUrl(null);
    setEnrollToken(null);
    try {
      const res = await apiPost<PairingResponse>('/v1/devices/pairing-sessions', { label });
      setPairing(res);
      const orgId = getOrgId() ?? '';
      // Payload format the Android app already parses (QrProvisioningManager):
      // JSON with https clusterUrl + short-lived single-use enrollment token.
      // No permanent API key is ever placed in the QR code.
      const payload = {
        clusterUrl: window.location.origin,
        enrollmentToken: res.pairingToken,
        organizationId: orgId,
        deviceName: label || undefined,
      };
      const url = await QRCode.toDataURL(JSON.stringify(payload), { width: 320, margin: 2 });
      setQrDataUrl(url);
      setSecondsLeft(res.expiresInSeconds);
      if (timerRef.current) clearInterval(timerRef.current);
      timerRef.current = setInterval(() => {
        setSecondsLeft((prev) => {
          if (prev === null || prev <= 1) {
            if (timerRef.current) clearInterval(timerRef.current);
            return 0;
          }
          return prev - 1;
        });
      }, 1000);
      setSuccess('Scan this QR code in the ALO Gateway app (Add device / QR enrollment). The token expires in 10 minutes and works once.');
      void loadSessions();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create pairing session');
    } finally {
      setBusy(false);
    }
  }

  async function createEnrollmentToken() {
    setError(null);
    try {
      const res = await apiPost<{ enrollmentToken: string }>('/v1/devices/enrollment-tokens', { label });
      setEnrollToken(res.enrollmentToken);
      setSuccess('Enrollment token created. Paste it into the app’s manual enrollment field, or encode it in your own QR workflow. It is single-use.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create enrollment token');
    }
  }

  const mm = secondsLeft !== null ? Math.floor(secondsLeft / 60) : 0;
  const ss = secondsLeft !== null ? secondsLeft % 60 : 0;

  return (
    <>
      <h2>Pair a device</h2>
      <p className="muted">
        Generate a short-lived, single-use pairing token. The QR code contains only that token,
        your server URL, and organization ID — never a permanent API key.
      </p>
      <ErrorBox error={error} />
      <SuccessBox message={success} />

      <div className="card">
        <label htmlFor="label">Device label (optional)</label>
        <input id="label" value={label} onChange={(e) => setLabel(e.target.value)} placeholder="Front desk phone" />
        <div className="row" style={{ marginTop: 14 }}>
          <button onClick={() => void createPairing()} disabled={busy}>
            {busy ? 'Generating…' : 'Generate pairing QR'}
          </button>
          <button className="secondary" onClick={() => void createEnrollmentToken()}>
            Create manual enrollment token
          </button>
        </div>

        {(qrDataUrl || pairing) && secondsLeft !== null && secondsLeft > 0 && (
          <div style={{ marginTop: 18 }}>
            {qrDataUrl && (
              // eslint-disable-next-line @next/next/no-img-element
              <img src={qrDataUrl} alt="Pairing QR code" width={280} height={280} />
            )}
            <p>
              Expires in <strong>{mm}:{String(ss).padStart(2, '0')}</strong> · single use
            </p>
          </div>
        )}
        {secondsLeft === 0 && <p className="error">This pairing code has expired. Generate a new one.</p>}
        {enrollToken && (
          <div style={{ marginTop: 14 }}>
            <div className="muted">Manual enrollment token (shown once):</div>
            <code>{enrollToken}</code>
          </div>
        )}
      </div>

      <div className="card">
        <h3>Recent pairing sessions</h3>
        {sessions.length === 0 ? (
          <p className="muted">None yet.</p>
        ) : (
          <table>
            <thead><tr><th>Created</th><th>Expires</th><th>Consumed</th><th>Device</th></tr></thead>
            <tbody>
              {sessions.map((s) => (
                <tr key={s.id}>
                  <td>{formatTime(s.createdAt)}</td>
                  <td>{formatTime(s.expiresAt)}</td>
                  <td>{s.consumedAt ? formatTime(s.consumedAt) : '— not used'}</td>
                  <td className="mono">{s.deviceId ?? '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
