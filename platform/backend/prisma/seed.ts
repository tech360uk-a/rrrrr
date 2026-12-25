/**
 * Idempotent seed. Secrets come ONLY from environment:
 *  - SUPER_ADMIN_EMAIL / SUPER_ADMIN_PASSWORD  (creates the first Super Admin)
 *  - OWNER_PHONES  (comma-separated E.164 numbers; only SHA-256 hash + last2
 *                   are stored, status starts PENDING_VERIFICATION)
 * No credentials or phone numbers are hardcoded here or anywhere in source.
 */
import { PrismaClient, UserRole } from '@prisma/client';
import * as crypto from 'crypto';

const prisma = new PrismaClient();

function sha256Hex(input: string): string {
  return crypto.createHash('sha256').update(input, 'utf8').digest('hex');
}

function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16);
  const derived = crypto.scryptSync(password, salt, 64) as Buffer;
  return `scrypt:${salt.toString('base64')}:${derived.toString('base64')}`;
}

async function main(): Promise<void> {
  const plans = [
    { name: 'FREE', monthlySmsQuota: 100, monthlyEmailQuota: 100, maxDevices: 1, maxApiKeys: 2, maxContacts: 500, priceCents: 0 },
    { name: 'STARTER', monthlySmsQuota: 2000, monthlyEmailQuota: 2000, maxDevices: 5, maxApiKeys: 5, maxContacts: 10000, priceCents: 1900 },
    { name: 'PRO', monthlySmsQuota: 20000, monthlyEmailQuota: 20000, maxDevices: 25, maxApiKeys: 20, maxContacts: 100000, priceCents: 14900 },
  ];
  for (const plan of plans) {
    await prisma.plan.upsert({
      where: { name: plan.name },
      create: plan,
      update: {},
    });
  }
  console.log('Plans seeded:', plans.map((p) => p.name).join(', '));

  const adminEmail = process.env.SUPER_ADMIN_EMAIL?.trim().toLowerCase();
  const adminPassword = process.env.SUPER_ADMIN_PASSWORD ?? '';
  if (adminEmail && adminPassword) {
    const existing = await prisma.user.findUnique({ where: { email: adminEmail } });
    if (!existing) {
      await prisma.user.create({
        data: {
          email: adminEmail,
          name: 'Platform Super Admin',
          passwordHash: hashPassword(adminPassword),
          role: UserRole.SUPER_ADMIN,
        },
      });
      console.log(`Super Admin created for ${adminEmail}`);
    } else {
      console.log('Super Admin already exists; left unchanged');
    }
  } else {
    console.log('SUPER_ADMIN_EMAIL/PASSWORD not set — skipping Super Admin bootstrap');
  }

  const ownerPhones = (process.env.OWNER_PHONES ?? '')
    .split(',')
    .map((s) => s.trim().replace(/\D/g, ''))
    .filter((d) => /^[1-9]\d{6,14}$/.test(d))
    .map((d) => `+${d}`);
  for (const phone of ownerPhones) {
    await prisma.ownerContact.upsert({
      where: { phoneHash: sha256Hex(phone) },
      create: {
        phoneHash: sha256Hex(phone),
        phoneLast2: phone.slice(-2),
        label: 'Owner (bootstrapped)',
        status: 'PENDING_VERIFICATION',
      },
      update: {},
    });
  }
  if (ownerPhones.length) {
    console.log(`Owner contacts bootstrapped: ${ownerPhones.length} (PENDING_VERIFICATION)`);
  }
}

main()
  .then(async () => {
    await prisma.$disconnect();
  })
  .catch(async (err) => {
    console.error(err);
    await prisma.$disconnect();
    process.exit(1);
  });
