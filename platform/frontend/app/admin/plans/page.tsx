'use client';

import { useEffect, useState } from 'react';
import { apiGet, apiPost } from '@/lib/api';
import { ErrorBox, SuccessBox } from '@/lib/ui';

interface PlanForm {
  id?: string; name: string; monthlySmsQuota: number; monthlyEmailQuota: number;
  maxDevices: number; maxApiKeys: number; maxContacts: number; priceCents: number;
}

const EMPTY: PlanForm = {
  name: '', monthlySmsQuota: 1000, monthlyEmailQuota: 1000,
  maxDevices: 5, maxApiKeys: 5, maxContacts: 10000, priceCents: 0,
};

export default function AdminPlansPage() {
  const [plans, setPlans] = useState<any[]>([]);
  const [form, setForm] = useState<PlanForm>({ ...EMPTY });
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  async function load() {
    try {
      setPlans(await apiGet<any[]>('/v1/admin/plans'));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load plans');
    }
  }

  useEffect(() => { void load(); }, []);

  async function save(e: React.FormEvent) {
    e.preventDefault();
    setError(null); setSuccess(null);
    try {
      await apiPost('/v1/admin/plans', form);
      setForm({ ...EMPTY });
      setSuccess('Plan saved.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save failed');
    }
  }

  const num = (key: keyof PlanForm) => (e: React.ChangeEvent<HTMLInputElement>) =>
    setForm((f) => ({ ...f, [key]: Number(e.target.value) }));

  return (
    <>
      <h2>Plans</h2>
      <ErrorBox error={error} />
      <SuccessBox message={success} />
      <form className="card" onSubmit={save}>
        <h3>{form.id ? 'Edit plan' : 'Create plan'}</h3>
        <label htmlFor="pname">Name</label>
        <input id="pname" required value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} placeholder="STARTER" />
        <div className="row">
          <div style={{ flex: 1, minWidth: 130 }}>
            <label htmlFor="psms">SMS / month</label>
            <input id="psms" type="number" min={0} value={form.monthlySmsQuota} onChange={num('monthlySmsQuota')} />
          </div>
          <div style={{ flex: 1, minWidth: 130 }}>
            <label htmlFor="pemail">Email / month</label>
            <input id="pemail" type="number" min={0} value={form.monthlyEmailQuota} onChange={num('monthlyEmailQuota')} />
          </div>
          <div style={{ flex: 1, minWidth: 130 }}>
            <label htmlFor="pdev">Max devices</label>
            <input id="pdev" type="number" min={0} value={form.maxDevices} onChange={num('maxDevices')} />
          </div>
          <div style={{ flex: 1, minWidth: 130 }}>
            <label htmlFor="pkey">Max API keys</label>
            <input id="pkey" type="number" min={0} value={form.maxApiKeys} onChange={num('maxApiKeys')} />
          </div>
          <div style={{ flex: 1, minWidth: 130 }}>
            <label htmlFor="pcontacts">Max contacts</label>
            <input id="pcontacts" type="number" min={0} value={form.maxContacts} onChange={num('maxContacts')} />
          </div>
          <div style={{ flex: 1, minWidth: 130 }}>
            <label htmlFor="pprice">Price (cents)</label>
            <input id="pprice" type="number" min={0} value={form.priceCents} onChange={num('priceCents')} />
          </div>
        </div>
        <div className="row" style={{ marginTop: 12 }}>
          <button type="submit">Save plan</button>
          {form.id && <button type="button" className="secondary" onClick={() => setForm({ ...EMPTY })}>Cancel edit</button>}
        </div>
      </form>

      <div className="card">
        {plans.length === 0 ? <p className="muted">No plans. Seed creates FREE / STARTER / PRO.</p> : (
          <table>
            <thead><tr><th>Name</th><th>SMS/mo</th><th>Email/mo</th><th>Devices</th><th>API keys</th><th>Contacts</th><th>Price</th><th></th></tr></thead>
            <tbody>
              {plans.map((p) => (
                <tr key={p.id}>
                  <td>{p.name}</td><td>{p.monthlySmsQuota}</td><td>{p.monthlyEmailQuota}</td>
                  <td>{p.maxDevices}</td><td>{p.maxApiKeys}</td><td>{p.maxContacts}</td>
                  <td>{(p.priceCents / 100).toFixed(2)}</td>
                  <td><button className="secondary" onClick={() => setForm({ ...p })}>Edit</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </>
  );
}
