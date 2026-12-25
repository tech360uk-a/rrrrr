'use client';

import { useEffect, useState } from 'react';
import { apiDelete, apiGet, apiPost } from '@/lib/api';
import { ErrorBox, formatTime, statusBadge } from '@/lib/ui';

export default function DevicesPage() {
  const [devices, setDevices] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);

  async function load() {
    try {
      setDevices(await apiGet<any[]>('/v1/devices'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load devices');
    }
  }

  useEffect(() => { void load(); }, []);

  async function act(id: string, action: 'suspend' | 'activate' | 'revoke') {
    setBusyId(id);
    setError(null);
    try {
      if (action === 'revoke') await apiDelete(`/v1/devices/${id}`);
      else await apiPost(`/v1/devices/${id}/${action}`, {});
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Action failed');
    } finally {
      setBusyId(null);
    }
  }

  return (
    <>
      <h2>Devices</h2>
      <p className="muted">Android devices paired to this organization. A device must be ACTIVE and heartbeating to receive SMS jobs.</p>
      <ErrorBox error={error} />
      <div className="card">
        {devices.length === 0 ? (
          <p className="muted">No devices paired yet. Use “Pair device (QR)” to generate a one-time pairing code.</p>
        ) : (
          <table>
            <thead>
              <tr><th>Device</th><th>Status</th><th>SIMs</th><th>Battery / network</th><th>Last heartbeat</th><th>Actions</th></tr>
            </thead>
            <tbody>
              {devices.map((d) => (
                <tr key={d.id}>
                  <td>
                    <div>{d.name}</div>
                    <div className="muted mono">{d.id}</div>
                    <div className="muted">{[d.manufacturer, d.model].filter(Boolean).join(' ')}</div>
                  </td>
                  <td>{statusBadge(d.status)}</td>
                  <td>{(d.sims ?? []).map((s: any) => (
                    <div key={s.id}>
                      Slot {s.slotIndex}: {s.carrierName ?? '—'} {s.isRoaming ? '(roaming)' : ''}
                    </div>
                  ))}</td>
                  <td>{d.batteryPercent ?? '—'}% · {d.networkType ?? '—'}</td>
                  <td>{formatTime(d.lastHeartbeatAt)}</td>
                  <td>
                    <div className="row">
                      {d.status === 'ACTIVE' && (
                        <button className="secondary" disabled={busyId === d.id} onClick={() => void act(d.id, 'suspend')}>Suspend</button>
                      )}
                      {d.status === 'SUSPENDED' && (
                        <button className="secondary" disabled={busyId === d.id} onClick={() => void act(d.id, 'activate')}>Activate</button>
                      )}
                      {d.status !== 'REVOKED' && (
                        <button className="danger" disabled={busyId === d.id} onClick={() => void act(d.id, 'revoke')}>Revoke</button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
