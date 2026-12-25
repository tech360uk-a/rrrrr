'use client';

import { useEffect, useState } from 'react';
import { apiDelete, apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox, statusBadge } from '@/lib/ui';

export default function ContactsPage() {
  const [contacts, setContacts] = useState<any[]>([]);
  const [groups, setGroups] = useState<any[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [name, setName] = useState('');
  const [phone, setPhone] = useState('');
  const [email, setEmail] = useState('');
  const [groupId, setGroupId] = useState('');
  const [importText, setImportText] = useState('');
  const [importGroupId, setImportGroupId] = useState('');

  async function load() {
    try {
      const [c, g] = await Promise.all([apiGet<any[]>('/v1/contacts?take=500'), apiGet<any[]>('/v1/contact-groups')]);
      setContacts(c); setGroups(g); setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load contacts');
    }
  }

  useEffect(() => { void load(); }, []);

  async function add(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/contacts', { name, phone, email: email || undefined, groupId: groupId || null });
      setName(''); setPhone(''); setEmail('');
      setSuccess('Contact saved.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save failed');
    }
  }

  async function doImport() {
    setError(null); setSuccess(null);
    const lines = importText.split('\n').map((l) => l.trim()).filter(Boolean);
    const parsed: Array<{ phone: string; name?: string; email?: string }> = [];
    const invalidLines: string[] = [];
    for (const line of lines) {
      const parts = line.split(',').map((p) => p.trim());
      const phonePart = parts.find((p) => /^\+?[\d\s-]{7,}$/.test(p));
      if (!phonePart) { invalidLines.push(line); continue; }
      parsed.push({ phone: phonePart, name: parts.find((p) => p !== phonePart) });
    }
    try {
      const res = await apiPost<{ created: number; duplicates: number; invalidCount: number }>(
        '/v1/contacts/import',
        { groupId: importGroupId || null, contacts: parsed },
      );
      setSuccess(`Import complete: ${res.created} created, ${res.duplicates} duplicates, ${res.invalidCount + invalidLines.length} invalid.`);
      setImportText('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Import failed');
    }
  }

  async function remove(id: string) {
    setError(null);
    try {
      await apiDelete(`/v1/contacts/${id}`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Delete failed');
    }
  }

  return (
    <>
      <h2>Contacts</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />

      <form className="card" onSubmit={add}>
        <h3>Add contact</h3>
        <div className="row">
          <div style={{ flex: 1, minWidth: 160 }}>
            <label htmlFor="cname">Name</label>
            <input id="cname" value={name} onChange={(e) => setName(e.target.value)} />
          </div>
          <div style={{ flex: 1, minWidth: 160 }}>
            <label htmlFor="cphone">Phone (E.164)</label>
            <input id="cphone" required value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+880…" />
          </div>
          <div style={{ flex: 1, minWidth: 160 }}>
            <label htmlFor="cemail">Email (optional)</label>
            <input id="cemail" type="email" value={email} onChange={(e) => setEmail(e.target.value)} />
          </div>
          <div style={{ flex: 1, minWidth: 160 }}>
            <label htmlFor="cgroup">Group</label>
            <select id="cgroup" value={groupId} onChange={(e) => setGroupId(e.target.value)}>
              <option value="">— none —</option>
              {groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
            </select>
          </div>
        </div>
        <div style={{ marginTop: 12 }}><button type="submit">Add contact</button></div>
      </form>

      <div className="card">
        <h3>Import contacts</h3>
        <p className="muted">One contact per line: <span className="mono">Name, +880…, email</span> (phone required). Duplicates and invalid rows are reported, not silently dropped.</p>
        <label htmlFor="igroup">Import into group</label>
        <select id="igroup" value={importGroupId} onChange={(e) => setImportGroupId(e.target.value)}>
          <option value="">— none —</option>
          {groups.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
        </select>
        <label htmlFor="import">Contacts</label>
        <textarea id="import" value={importText} onChange={(e) => setImportText(e.target.value)} placeholder={"Rahim, +8801711000010\nFatema, +8801811000020"} />
        <div style={{ marginTop: 10 }}><button onClick={() => void doImport()}>Import</button></div>
      </div>

      <div className="card">
        {contacts.length === 0 ? (
          <p className="muted">No contacts yet.</p>
        ) : (
          <table>
            <thead><tr><th>Name</th><th>Phone</th><th>Group</th><th>Consent</th><th></th></tr></thead>
            <tbody>
              {contacts.map((c) => (
                <tr key={c.id}>
                  <td>{c.name ?? '—'}</td>
                  <td className="mono">{c.phone}</td>
                  <td>{c.group?.name ?? '—'}</td>
                  <td>{statusBadge(c.consentStatus)}</td>
                  <td><button className="danger" onClick={() => void remove(c.id)}>Delete</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
