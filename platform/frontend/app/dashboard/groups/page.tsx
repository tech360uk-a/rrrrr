'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox } from '@/lib/ui';

export default function GroupsPage() {
  const [groups, setGroups] = useState<any[]>([]);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  async function load() {
    try {
      setGroups(await apiGet<any[]>('/v1/contact-groups'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load groups');
    }
  }

  useEffect(() => { void load(); }, []);

  async function create(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/contact-groups', { name, description: description || undefined });
      setName(''); setDescription('');
      setSuccess('Group created.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Create failed');
    }
  }

  return (
    <>
      <h2>Contact groups</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <form className="card" onSubmit={create}>
        <label htmlFor="gname">Group name</label>
        <input id="gname" required value={name} onChange={(e) => setName(e.target.value)} />
        <label htmlFor="gdesc">Description</label>
        <input id="gdesc" value={description} onChange={(e) => setDescription(e.target.value)} />
        <div style={{ marginTop: 12 }}><button type="submit">Create group</button></div>
      </form>
      <div className="card">
        {groups.length === 0 ? <p className="muted">No groups yet.</p> : (
          <table>
            <thead><tr><th>Name</th><th>Description</th><th>Contacts</th><th>Campaigns</th></tr></thead>
            <tbody>
              {groups.map((g) => (
                <tr key={g.id}>
                  <td>{g.name}</td><td>{g.description ?? '—'}</td>
                  <td>{g._count?.contacts ?? 0}</td><td>{g._count?.campaigns ?? 0}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
