'use client';

import Link from 'next/link';
import { usePathname, useRouter } from 'next/navigation';
import { useEffect } from 'react';
import { useMe } from '@/lib/ui';

const NAV = [
  { href: '/admin', label: 'Overview' },
  { href: '/admin/organizations', label: 'Organizations' },
  { href: '/admin/users', label: 'Users' },
  { href: '/admin/plans', label: 'Plans' },
  { href: '/admin/smtp', label: 'SMTP & integrations' },
  { href: '/admin/owner-contacts', label: 'Owner contacts' },
  { href: '/admin/audit-logs', label: 'Audit logs' },
];

export default function AdminLayout({ children }: { children: React.ReactNode }) {
  const pathname = usePathname();
  const router = useRouter();
  const { me, loading } = useMe();

  useEffect(() => {
    if (!loading && me && me.role !== 'SUPER_ADMIN') {
      router.replace('/dashboard');
    }
  }, [loading, me, router]);

  if (loading) return <div className="center-wrap">Checking Super Admin access…</div>;
  if (!me || me.role !== 'SUPER_ADMIN') {
    return <div className="center-wrap">Super Admin access required.</div>;
  }

  return (
    <div className="layout">
      <aside className="sidebar">
        <h1>Super Admin</h1>
        {NAV.map((item) => (
          <Link key={item.href} href={item.href} className={pathname === item.href ? 'active' : undefined}>
            {item.label}
          </Link>
        ))}
        <Link href="/dashboard">← Customer portal</Link>
        <div className="spacer" />
        <span className="muted">{me.email}</span>
      </aside>
      <main className="main">{children}</main>
    </div>
  );
}
