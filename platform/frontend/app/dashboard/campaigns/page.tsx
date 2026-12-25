'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox, formatTime, statusBadge } from '@/lib/ui';

export default function CampaignsPage() {
  const [campaigns, setCampaigns] = useState<any[]>([]);
  const [templates, setTemplates] = useState<any[]>([]);
  const [groups, setGroups] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);

  const [name, setName] = useState('');
  const [templateId, setTemplateId] = useState('');
  const [groupId, setGroupId] = useState('');
  const [body, setBody] = useState('');
  const [scheduledAt, setScheduledAt] = useState('');

  async function load() {
    try {
      const [c, t, g] = await Promise.all([
        apiGet<any[]>('/v1/campaigns'),
        apiGet<any[]>('/v1/templates'),
        apiGet<any[]>('/v1/contact-groups'),
      ]);
      setCampaigns(c); setTemplates(t); setGroups(g);
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load campaigns');
    }
  }

  useEffect(() => { void load(); }, []);

  async function create(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/campaigns', {
        name,
        templateId: templateId || null,
        groupId: groupId || null,
        body: templateId ? null : body,
        scheduledAt: scheduledAt ? new Date(scheduledAt).toISOString() : null,
      });
      setName(''); setBody(''); setScheduledAt('');
      setSuccess('Campaign created. Launch it when ready — suppressed/opted-out contacts are excluded server-side.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Create failed');
    }
  }

  async function act(id: string, action: 'launch' | 'pause' | 'resume' | 'cancel') {
    setBusyId(id); setError(null); setSuccess(null);
    try {
      const res: any = await apiPost(`/v1/campaigns/${id}/${action}`, {});
      if (action === 'launch' && res && typeof res.created === 'number') {
        setSuccess(`Campaign launched: ${res.created} messages queued, ${res.skippedSuppressed} skipped (suppressed/opted-out), ${res.skippedQuota} skipped (quota).`);
      } else {
        setSuccess(`Campaign ${action} complete.`);
      }
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Action failed');
    } finally {
      setBusyId(null);
    }
  }

  return (
    <>
      <h2>Campaigns</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />

      <form className="card" onSubmit={create}>
        <h3>Create campaign</h3>
        <label htmlFor="cname">Name</label>
        <input id="cname" required value={name} onChange={(e) => setName(e.target.value)} />
        <label htmlFor="ctpl">Template (optional)</label>
        <select id="ctpl" value={templateId} onChange={(e) => setTemplateId(e.target.value)}>
          <option value="">— write body directly —</option>
          {templates.map((t) => <option key={t.id} value={t.id}>{t.name}</option>)}
        </select>
        {!templateId && (
          <>
            <label htmlFor="cbody">Message body (supports {'{{name}}'}, {'{{phone}}'})</label>
            <textarea id="cbody" required={!templateId} value={body} onChange={(e) => setBody(e.target.value)} />
          </>
        )}
        <label htmlFor="cgroup">Audience group (empty = all contacts)</label>
        <select id="cgroup" value={groupId} onChange={(e) => setGroupId(e.target.value)}>
          <option value="">All contacts</option>
          {groups.map((g) => <option key={g.id} value={g.id}>{g.name} ({g._count?.contacts ?? 0})</option>)}
        </select>
        <label htmlFor="csched">Schedule for later (optional)</label>
        <input id="csched" type="datetime-local" value={scheduledAt} onChange={(e) => setScheduledAt(e.target.value)} />
        <div style={{ marginTop: 12 }}>
          <button type="submit">Create campaign</button>
        </div>
      </form>

      <div className="card">
        {campaigns.length === 0 ? (
          <p className="muted">No campaigns yet.</p>
        ) : (
          <table>
            <thead><tr><th>Campaign</th><th>Status</th><th>Messages</th><th>Scheduled</th><th>Created</th><th>Actions</th></tr></thead>
            <tbody>
              {campaigns.map((c) => (
                <tr key={c.id}>
                  <td>{c.name}</td>
                  <td>{statusBadge(c.status)}</td>
                  <td>
                    <Link href={`/dashboard/messages?campaignId=${c.id}`}>{c._count?.messages ?? 0}</Link>
                  </td>
                  <td>{c.scheduledAt ? formatTime(c.scheduledAt) : '—'}</td>
                  <td>{formatTime(c.createdAt)}</td>
                  <td>
                    <div className="row">
                      {(c.status === 'DRAFT' || c.status === 'SCHEDULED') && (
                        <button disabled={busyId === c.id} onClick={() => void act(c.id, 'launch')}>Launch</button>
                      )}
                      {c.status === 'RUNNING' && (
                        <button className="secondary" disabled={busyId === c.id} onClick={() => void act(c.id, 'pause')}>Pause</button>
                      )}
                      {c.status === 'PAUSED' && (
                        <button disabled={busyId === c.id} onClick={() => void act(c.id, 'resume')}>Resume</button>
                      )}
                      {!['COMPLETED', 'CANCELLED'].includes(c.status) && (
                        <button className="danger" disabled={busyId === c.id} onClick={() => void act(c.id, 'cancel')}>Cancel</button>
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
