'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox } from '@/lib/ui';

export default function TemplatesPage() {
  const [templates, setTemplates] = useState<any[]>([]);
  const [name, setName] = useState('');
  const [body, setBody] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  async function load() {
    try {
      setTemplates(await apiGet<any[]>('/v1/templates'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load templates');
    }
  }

  useEffect(() => { void load(); }, []);

  async function create(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/templates', { name, body });
      setName(''); setBody('');
      setSuccess('Template created.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Create failed');
    }
  }

  return (
    <>
      <h2>Message templates</h2>
      <p className="muted">Placeholders: {'{{name}}'}, {'{{phone}}'}, {'{{email}}'} — replaced per contact at campaign launch.</p>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <form className="card" onSubmit={create}>
        <label htmlFor="tname">Template name</label>
        <input id="tname" required value={name} onChange={(e) => setName(e.target.value)} placeholder="delivery_notice" />
        <label htmlFor="tbody">Body</label>
        <textarea id="tbody" required value={body} onChange={(e) => setBody(e.target.value)} placeholder="Hello {{name}}, your parcel is on its way." />
        <div style={{ marginTop: 12 }}><button type="submit">Create template</button></div>
      </form>
      <div className="card">
        {templates.length === 0 ? <p className="muted">No templates yet.</p> : (
          <table>
            <thead><tr><th>Name</th><th>Channel</th><th>Body</th></tr></thead>
            <tbody>
              {templates.map((t) => (
                <tr key={t.id}><td className="mono">{t.name}</td><td>{t.channel}</td><td>{t.body}</td></tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
