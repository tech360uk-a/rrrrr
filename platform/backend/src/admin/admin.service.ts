import {
  BadRequestException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { Prisma } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import {
  EncryptionVault, normalizePhone, sha256Hex,
} from '../common/security';
import { AuditService } from '../audit/audit.service';

@Injectable()
export class AdminService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly vault: EncryptionVault,
    private readonly audit: AuditService,
  ) {}

  async overview() {
    const [organizations, users, devices, messages, campaigns, pendingOwners] = await Promise.all([
      this.prisma.organization.count(),
      this.prisma.user.count(),
      this.prisma.device.groupBy({ by: ['status'], _count: { _all: true } }),
      this.prisma.message.groupBy({ by: ['status'], _count: { _all: true } }),
      this.prisma.campaign.count({ where: { status: 'RUNNING' } }),
      this.prisma.ownerContact.count({ where: { status: 'PENDING_VERIFICATION' } }),
    ]);
    return {
      organizations,
      users,
      devicesByStatus: devices,
      messagesByStatus: messages,
      runningCampaigns: campaigns,
      pendingOwnerContacts: pendingOwners,
    };
  }

  listOrganizations(take: number, skip: number) {
    return this.prisma.organization.findMany({
      orderBy: { createdAt: 'desc' },
      take, skip,
      include: {
        plan: true,
        _count: { select: { devices: true, messages: true, memberships: true } },
      },
    });
  }

  async setOrganizationActive(id: string, isActive: boolean, actorId: string) {
    const org = await this.prisma.organization.findUnique({ where: { id } });
    if (!org) throw new NotFoundException('Organization not found');
    const updated = await this.prisma.organization.update({ where: { id }, data: { isActive } });
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: isActive ? 'admin.organization.activate' : 'admin.organization.suspend',
      entityType: 'Organization', entityId: id,
    });
    return updated;
  }

  listUsers(take: number, skip: number) {
    return this.prisma.user.findMany({
      orderBy: { createdAt: 'desc' },
      take, skip,
      select: {
        id: true, email: true, name: true, role: true, isActive: true,
        lastLoginAt: true, createdAt: true,
        _count: { select: { memberships: true } },
      },
    });
  }

  async setUserActive(id: string, isActive: boolean, actorId: string) {
    if (id === actorId && !isActive) {
      throw new BadRequestException('You cannot deactivate your own account');
    }
    const user = await this.prisma.user.findUnique({ where: { id } });
    if (!user) throw new NotFoundException('User not found');
    const updated = await this.prisma.user.update({
      where: { id },
      data: { isActive },
      select: { id: true, email: true, role: true, isActive: true },
    });
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: isActive ? 'admin.user.activate' : 'admin.user.deactivate',
      entityType: 'User', entityId: id,
    });
    return updated;
  }

  // Plans
  listPlans() {
    return this.prisma.plan.findMany({ orderBy: { priceCents: 'asc' } });
  }

  async upsertPlan(
    actorId: string,
    input: {
      id?: string; name: string; monthlySmsQuota: number; monthlyEmailQuota: number;
      maxDevices: number; maxApiKeys: number; maxContacts: number; priceCents: number;
      isActive?: boolean;
    },
  ) {
    const name = (input.name ?? '').trim();
    if (!name) throw new BadRequestException('Plan name is required');
    const data = {
      name,
      monthlySmsQuota: input.monthlySmsQuota,
      monthlyEmailQuota: input.monthlyEmailQuota,
      maxDevices: input.maxDevices,
      maxApiKeys: input.maxApiKeys,
      maxContacts: input.maxContacts,
      priceCents: input.priceCents,
      isActive: input.isActive ?? true,
    };
    const row = input.id
      ? await this.prisma.plan.update({ where: { id: input.id }, data })
      : await this.prisma.plan.upsert({
          where: { name },
          create: data,
          update: data,
        });
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: 'admin.plan.upsert', entityType: 'Plan', entityId: row.id,
      detail: `name=${name}`,
    });
    return row;
  }

  // SMTP settings (password never returned)
  async getSmtpSettings() {
    const row = await this.prisma.smtpSettings.findUnique({ where: { id: 'singleton' } });
    if (!row) {
      return {
        host: null, port: 587, username: null, fromEmail: null, fromName: null,
        useTls: true, hasPassword: false,
      };
    }
    const { passwordEnc, ...safe } = row;
    return { ...safe, hasPassword: !!passwordEnc };
  }

  async updateSmtpSettings(
    actorId: string,
    input: {
      host?: string | null; port?: number; username?: string | null;
      password?: string | null; clearPassword?: boolean;
      fromEmail?: string | null; fromName?: string | null; useTls?: boolean;
    },
  ) {
    const data: Prisma.SmtpSettingsUpdateInput = {};
    if (input.host !== undefined) data.host = input.host?.trim() || null;
    if (input.port !== undefined) data.port = input.port;
    if (input.username !== undefined) data.username = input.username?.trim() || null;
    if (input.fromEmail !== undefined) data.fromEmail = input.fromEmail?.trim() || null;
    if (input.fromName !== undefined) data.fromName = input.fromName?.trim() || null;
    if (input.useTls !== undefined) data.useTls = input.useTls;
    if (input.clearPassword) data.passwordEnc = null;
    else if (input.password) data.passwordEnc = this.vault.encrypt(input.password);
    const row = await this.prisma.smtpSettings.upsert({
      where: { id: 'singleton' },
      create: { id: 'singleton', ...(data as Prisma.SmtpSettingsCreateInput) },
      update: data,
    });
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: 'admin.smtp.update', entityType: 'SmtpSettings', entityId: 'singleton',
      detail: `host=${row.host ?? ''}`,
    });
    return this.getSmtpSettings();
  }

  // Integrations (optional WhatsApp bridge; key never returned)
  async getIntegrations() {
    const row = await this.prisma.integrationSettings.findUnique({ where: { id: 'singleton' } });
    return {
      whatsappBridgeUrl: row?.whatsappBridgeUrl ?? null,
      hasWhatsappApiKey: !!row?.whatsappApiKeyEnc,
    };
  }

  async updateIntegrations(
    actorId: string,
    input: { whatsappBridgeUrl?: string | null; whatsappApiKey?: string | null; clearWhatsappApiKey?: boolean },
  ) {
    const data: Record<string, unknown> = {};
    if (input.whatsappBridgeUrl !== undefined) {
      data.whatsappBridgeUrl = input.whatsappBridgeUrl?.trim() || null;
    }
    if (input.clearWhatsappApiKey) data.whatsappApiKeyEnc = null;
    else if (input.whatsappApiKey) {
      data.whatsappApiKeyEnc = this.vault.encrypt(input.whatsappApiKey);
    }
    await this.prisma.integrationSettings.upsert({
      where: { id: 'singleton' },
      create: { id: 'singleton', ...(data as Prisma.IntegrationSettingsCreateInput) },
      update: data as Prisma.IntegrationSettingsUpdateInput,
    });
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: 'admin.integrations.update', entityType: 'IntegrationSettings', entityId: 'singleton',
    });
    return this.getIntegrations();
  }

  // Audit
  listAudit(filter: { organizationId?: string; take: number; skip: number }) {
    return this.prisma.auditLog.findMany({
      where: filter.organizationId ? { organizationId: filter.organizationId } : {},
      orderBy: { createdAt: 'desc' },
      take: filter.take,
      skip: filter.skip,
    });
  }

  // Owner contacts: bootstrap-verified numbers. Only hash + last2 ever stored
  // or returned. Status starts PENDING_VERIFICATION and can only be VERIFIED
  // by an explicit Super Admin action (never automatically).
  listOwnerContacts() {
    return this.prisma.ownerContact.findMany({ orderBy: { createdAt: 'desc' } });
  }

  async addOwnerContact(actorId: string, input: { phone: string; label?: string }) {
    const phone = normalizePhone(input.phone ?? '');
    if (!phone) throw new BadRequestException('Invalid phone number');
    const row = await this.prisma.ownerContact.upsert({
      where: { phoneHash: sha256Hex(phone) },
      create: {
        phoneHash: sha256Hex(phone),
        phoneLast2: phone.slice(-2),
        label: input.label ?? null,
        status: 'PENDING_VERIFICATION',
      },
      update: { label: input.label ?? undefined },
    });
    const { phoneHash: _h, ...safe } = row;
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: 'admin.owner_contact.add', entityType: 'OwnerContact', entityId: row.id,
      detail: `last2=${row.phoneLast2} status=${row.status}`,
    });
    return safe;
  }

  async verifyOwnerContact(actorId: string, id: string, note?: string) {
    const row = await this.prisma.ownerContact.findUnique({ where: { id } });
    if (!row) throw new NotFoundException('Owner contact not found');
    const updated = await this.prisma.ownerContact.update({
      where: { id },
      data: {
        status: 'VERIFIED',
        verificationNote: note ?? 'Verified by Super Admin',
        verifiedAt: new Date(),
      },
    });
    const { phoneHash: _h, ...safe } = updated;
    await this.audit.record({
      userId: actorId, actorType: 'SUPER_ADMIN',
      action: 'admin.owner_contact.verify', entityType: 'OwnerContact', entityId: id,
      detail: `last2=${updated.phoneLast2}`,
    });
    return safe;
  }
}
