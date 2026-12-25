import type { Metadata } from 'next';
import './globals.css';

export const metadata: Metadata = {
  title: 'ALO Gateway',
  description: 'Independent SMS Gateway platform — customer portal and Super Admin',
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body>{children}</body>
    </html>
  );
}
