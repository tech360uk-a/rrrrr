'use client';

import { useState } from 'react';
import { apiPost } from '@/lib/api';
import { downloadCsv } from '@/lib/csv';
import { ErrorBox, formatTime, statusBadge } from '@/lib/ui';

interface SandboxLogEntry {
  id: string;
  direction: 'OUTBOUND' | 'INBOUND';
  phone: string;
  body: string;
  outcome: string;
  webhookQueued: boolean;
  timestamp: string;
  detail: string;
}

export default function SandboxPage() {
  const [outTo, setOutTo] = useState('+8801700000001');
  const [outMsg, setOutMsg] = useState('Test sandbox dispatch from ALO Gateway');
  const [outOutcome, setOutOutcome] = useState<'DELIVERED' | 'SENT' | 'FAILED'>('DELIVERED');
  const [outErrorCode, setOutErrorCode] = useState('SIMULATED_CARRIER_REJECT');
  const [outWebhooks, setOutWebhooks] = useState(true);
  const [outBusy, setOutBusy] = useState(false);

  const [inFrom, setInFrom] = useState('+8801700000001');
  const [inMsg, setInMsg] = useState('STOP');
  const [inWebhooks, setInWebhooks] = useState(true);
  const [inBusy, setInBusy] = useState(false);

  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [logs, setLogs] = useState<SandboxLogEntry[]>([]);

  async function runOutbound(e: React.FormEvent) {
    e.preventDefault();
    setOutBusy(true);
    setError(null);
    setNotice(null);
    try {
      const res = await apiPost<any>('/v1/sandbox/outbound', {
        to: outTo,
        message: outMsg,
        outcome: outOutcome,
        dispatchWebhooks: outWebhooks,
        errorCode: outOutcome === 'FAILED' ? outErrorCode : undefined,
      });
      const steps = (res.timeline ?? []).map((t: any) => t.status).join(' → ');
      setLogs((prev) => [
        {
          id: res.messageId,
          direction: 'OUTBOUND',
          phone: res.to,
          body: res.body,
          outcome: res.finalStatus,
          webhookQueued: outWebhooks,
          timestamp: new Date().toISOString(),
          detail: `SIMULATED lifecycle: ${steps} (${res.segmentCount} seg)`,
        },
        ...prev,
      ]);
      setNotice(`SIMULATED outbound complete (${steps}). ${outWebhooks ? 'Signed webhooks queued for active subscribers.' : 'Webhook dispatch skipped.'}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Outbound simulation failed');
    } finally {
      setOutBusy(false);
    }
  }

  async function runInbound(e: React.FormEvent) {
    e.preventDefault();
    setInBusy(true);
    setError(null);
    setNotice(null);
    try {
      const res = await apiPost<any>('/v1/sandbox/inbound', {
        from: inFrom,
        message: inMsg,
        dispatchWebhooks: inWebhooks,
      });
      const effect = res.wouldSuppress
        ? 'Would add recipient to suppression list (OPT_OUT)'
        : res.wouldUnsuppress
          ? 'Would remove suppression (OPT_IN)'
          : res.classification === 'HELP'
            ? 'Detected HELP keyword'
            : 'Standard inbound message';
      setLogs((prev) => [
        {
          id: res.messageId,
          direction: 'INBOUND',
          phone: res.from,
          body: res.body,
          outcome: res.classification,
          webhookQueued: Boolean(res.webhookQueued),
          timestamp: res.receivedAt ?? new Date().toISOString(),
          detail: `SIMULATED: ${effect}`,
        },
        ...prev,
      ]);
      setNotice(`SIMULATED inbound classified as ${res.classification}. ${res.webhookQueued ? 'message.received webhook queued.' : 'Webhook dispatch skipped.'}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Inbound simulation failed');
    } finally {
      setInBusy(false);
    }
  }

  function exportLogsCsv() {
    const stamp = new Date().toISOString().slice(0, 10);
    downloadCsv(
      `alo-sandbox-trace-${stamp}.csv`,
      ['SimulationID', 'Direction', 'Phone', 'Body', 'Outcome', 'WebhookQueued', 'Simulated', 'Timestamp', 'Detail'],
      logs.map((l) => [l.id, l.direction, l.phone, l.body, l.outcome, l.webhookQueued ? 'YES' : 'NO', 'TRUE', l.timestamp, l.detail]),
    );
  }

  return (
    <>
      <div className="row" style={{ alignItems: 'center' }}>
        <h2 style={{ margin: 0 }}>SMS Sandbox Simulator</h2>
        <span className="badge warn" style={{ marginLeft: 10 }}>SIMULATED — NO REAL SIM</span>
      </div>
      <p className="muted" style={{ marginTop: 8 }}>
        Test outbound webhook lifecycles and inbound SMS keyword handling (STOP / START / HELP) without a paired Android phone.
        <strong> Nothing sent here touches a physical SIM or carrier network, and all payloads include <span className="mono">simulated: true</span>.</strong>
      </p>
      <ErrorBox error={error} />
      {notice && <div className="success">{notice}</div>}

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(320px, 1fr))', gap: 16 }}>
        <form className="card" onSubmit={runOutbound}>
          <h3>Simulate outbound dispatch</h3>
          <label htmlFor="sim-out-to">Recipient (E.164)</label>
          <input id="sim-out-to" required value={outTo} onChange={(e) => setOutTo(e.target.value)} placeholder="+8801700000001" />
          <label htmlFor="sim-out-msg">Message body</label>
          <textarea id="sim-out-msg" rows={3} required value={outMsg} onChange={(e) => setOutMsg(e.target.value)} />
          <label htmlFor="sim-out-outcome">Simulated outcome</label>
          <select id="sim-out-outcome" value={outOutcome} onChange={(e) => setOutOutcome(e.target.value as any)}>
            <option value="DELIVERED">DELIVERED (ACCEPTED → SENDING → SENT → DELIVERED)</option>
            <option value="SENT">SENT (ACCEPTED → SENDING → SENT)</option>
            <option value="FAILED">FAILED (ACCEPTED → SENDING → FAILED)</option>
          </select>
          {outOutcome === 'FAILED' && (
            <>
              <label htmlFor="sim-out-err">Simulated error code</label>
              <input id="sim-out-err" value={outErrorCode} onChange={(e) => setOutErrorCode(e.target.value)} />
            </>
          )}
          <label style={{ display: 'flex', gap: 8, alignItems: 'center', marginTop: 12, color: 'var(--text)' }}>
            <input type="checkbox" style={{ width: 'auto' }} checked={outWebhooks} onChange={(e) => setOutWebhooks(e.target.checked)} />
            Fire signed webhooks to active subscribers
          </label>
          <div style={{ marginTop: 12 }}>
            <button type="submit" disabled={outBusy}>{outBusy ? 'Simulating…' : 'Run outbound simulation'}</button>
          </div>
        </form>

        <form className="card" onSubmit={runInbound}>
          <h3>Simulate inbound SMS reply</h3>
          <label htmlFor="sim-in-from">Sender (E.164)</label>
          <input id="sim-in-from" required value={inFrom} onChange={(e) => setInFrom(e.target.value)} placeholder="+8801700000001" />
          <label htmlFor="sim-in-msg">Reply text</label>
          <textarea id="sim-in-msg" rows={3} required value={inMsg} onChange={(e) => setInMsg(e.target.value)} />
          <div className="row" style={{ marginTop: 8 }}>
            {['STOP', 'START', 'HELP', 'Thanks, received!'].map((preset) => (
              <button key={preset} type="button" className="secondary" onClick={() => setInMsg(preset)}>
                {preset}
              </button>
            ))}
          </div>
          <label style={{ display: 'flex', gap: 8, alignItems: 'center', marginTop: 12, color: 'var(--text)' }}>
            <input type="checkbox" style={{ width: 'auto' }} checked={inWebhooks} onChange={(e) => setInWebhooks(e.target.checked)} />
            Fire <span className="mono">message.received</span> webhook
          </label>
          <div style={{ marginTop: 12 }}>
            <button type="submit" disabled={inBusy}>{inBusy ? 'Simulating…' : 'Run inbound simulation'}</button>
          </div>
        </form>
      </div>

      <div className="card">
        <div className="row" style={{ alignItems: 'center', marginBottom: 10 }}>
          <h3 style={{ margin: 0 }}>Simulation trace (this session)</h3>
          <div className="spacer" />
          <button type="button" className="secondary" disabled={logs.length === 0} onClick={exportLogsCsv}>
            Export CSV
          </button>
        </div>
        {logs.length === 0 ? (
          <p className="muted">No simulations run yet. Trigger an outbound or inbound event above.</p>
        ) : (
          <table>
            <thead>
              <tr><th>ID</th><th>Direction</th><th>Phone</th><th>Body</th><th>Outcome</th><th>Webhook</th><th>Time</th><th>Notes</th></tr>
            </thead>
            <tbody>
              {logs.map((l) => (
                <tr key={l.id}>
                  <td className="mono">{l.id}</td>
                  <td>{l.direction}</td>
                  <td className="mono">{l.phone}</td>
                  <td>{l.body}</td>
                  <td>{statusBadge(l.outcome)}</td>
                  <td>{l.webhookQueued ? 'Queued' : 'Skipped'}</td>
                  <td>{formatTime(l.timestamp)}</td>
                  <td className="muted">{l.detail}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
