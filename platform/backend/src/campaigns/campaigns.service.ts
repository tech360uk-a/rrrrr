import {
  BadRequestException,
  ForbiddenException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { CampaignStatus, ConsentStatus, Prisma } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import { normalizePhone } from '../common/security';
import { AuditService } from '../audit/audit.service';
import { MessagesService } from '../messages/messages.service';
import { WebhooksService } from '../webhooks/webhooks.service';

@Injectable()
export class CampaignsService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly audit: AuditService,
    private readonly messages: MessagesService,
    private readonly webhooks: WebhooksService,
  ) {}

  // ---------- Contacts & groups ----------

  listGroups(organizationId: string) {
    return this.prisma.contactGroup.findMany({
      where: { organizationId },
      include: { _count: { select: { contacts: true, campaigns: true } } },
      orderBy: { name: 'asc' },
    });
  }

  async createGroup(organizationId: string, actorUserId: string | null, input: { name: string; description?: string }) {
    const name = (input.name ?? '').trim();
    if (!name) throw new BadRequestException('Group name is required');
    const row = await this.prisma.contactGroup.create({
      data: { organizationId, name, description: input.description ?? null },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'contact_group.create', entityType: 'ContactGroup', entityId: row.id,
    });
    return row;
  }

  listContacts(
    organizationId: string,
    filter: { groupId?: string; search?: string; consentStatus?: string; take: number; skip: number },
  ) {
    const where: Prisma.ContactWhereInput = { organizationId };
    if (filter.groupId) where.groupId = filter.groupId;
    if (filter.consentStatus) {
      if (!Object.values(ConsentStatus).includes(filter.consentStatus.toUpperCase() as ConsentStatus)) {
        throw new BadRequestException('Invalid consentStatus');
      }
      where.consentStatus = filter.consentStatus.toUpperCase() as ConsentStatus;
    }
    if (filter.search) {
      where.OR = [
        { phone: { contains: filter.search } },
        { name: { contains: filter.search, mode: 'insensitive' } },
      ];
    }
    return this.prisma.contact.findMany({
      where,
      orderBy: { createdAt: 'desc' },
      take: filter.take,
      skip: filter.skip,
      include: { group: { select: { id: true, name: true } } },
    });
  }

  async createContact(
    organizationId: string,
    actorUserId: string | null,
    input: { name?: string; phone: string; email?: string; groupId?: string | null; consentStatus?: string },
  ) {
    const phone = normalizePhone(input.phone ?? '');
    if (!phone) throw new BadRequestException('Invalid phone number (E.164 expected)');
    if (input.groupId) {
      const group = await this.prisma.contactGroup.findFirst({
        where: { id: input.groupId, organizationId },
      });
      if (!group) throw new NotFoundException('Contact group not found');
    }
    let consent: ConsentStatus = ConsentStatus.UNKNOWN;
    if (input.consentStatus) {
      const up = input.consentStatus.toUpperCase();
      if (!Object.values(ConsentStatus).includes(up as ConsentStatus)) {
        throw new BadRequestException('Invalid consentStatus');
      }
      consent = up as ConsentStatus;
    }
    const row = await this.prisma.contact.upsert({
      where: { organizationId_phone: { organizationId, phone } },
      create: {
        organizationId, phone, name: input.name ?? null,
        email: input.email ?? null, groupId: input.groupId ?? null, consentStatus: consent,
      },
      update: {
        name: input.name ?? undefined, email: input.email ?? undefined,
        groupId: input.groupId ?? undefined,
        ...(input.consentStatus ? { consentStatus: consent } : {}),
      },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'contact.upsert', entityType: 'Contact', entityId: row.id,
      detail: `phone=${phone}`,
    });
    return row;
  }

  async importContacts(
    organizationId: string,
    actorUserId: string | null,
    input: {
      groupId?: string | null;
      contacts: Array<{ name?: string; phone: string; email?: string }>;
    },
  ) {
    const list = input.contacts ?? [];
    if (!list.length) throw new BadRequestException('contacts must not be empty');
    if (list.length > 5000) throw new BadRequestException('Import limited to 5000 contacts per request');
    if (input.groupId) {
      const group = await this.prisma.contactGroup.findFirst({
        where: { id: input.groupId, organizationId },
      });
      if (!group) throw new NotFoundException('Contact group not found');
    }
    const org = await this.prisma.organization.findUnique({
      where: { id: organizationId },
      include: { plan: true },
    });
    const maxContacts = org?.plan?.maxContacts ?? 10000;
    const existingCount = await this.prisma.contact.count({ where: { organizationId } });

    let created = 0;
    let duplicates = 0;
    const invalid: string[] = [];
    const seen = new Set<string>();
    for (const c of list) {
      const phone = normalizePhone(c.phone ?? '');
      if (!phone) {
        invalid.push(String(c.phone ?? ''));
        continue;
      }
      if (seen.has(phone)) {
        duplicates++;
        continue;
      }
      seen.add(phone);
      const existing = await this.prisma.contact.findUnique({
        where: { organizationId_phone: { organizationId, phone } },
        select: { id: true },
      });
      if (existing) {
        duplicates++;
        continue;
      }
      if (existingCount + created >= maxContacts) {
        throw new ForbiddenException(`Plan contact limit (${maxContacts}) reached`);
      }
      await this.prisma.contact.create({
        data: {
          organizationId, phone, name: c.name ?? null,
          email: c.email ?? null, groupId: input.groupId ?? null,
        },
      });
      created++;
    }
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'contact.import', entityType: 'Contact',
      detail: `created=${created} duplicates=${duplicates} invalid=${invalid.length}`,
    });
    return { created, duplicates, invalidCount: invalid.length, invalid: invalid.slice(0, 20) };
  }

  async deleteContact(organizationId: string, actorUserId: string | null, id: string) {
    const row = await this.prisma.contact.findFirst({ where: { id, organizationId } });
    if (!row) throw new NotFoundException('Contact not found');
    await this.prisma.contact.delete({ where: { id } });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'contact.delete', entityType: 'Contact', entityId: id,
    });
    return { ok: true };
  }

  // ---------- Templates ----------

  listTemplates(organizationId: string) {
    return this.prisma.template.findMany({
      where: { organizationId },
      orderBy: { updatedAt: 'desc' },
    });
  }

  async createTemplate(
    organizationId: string,
    actorUserId: string | null,
    input: { name: string; body: string; subject?: string; channel?: string },
  ) {
    const name = (input.name ?? '').trim();
    const body = (input.body ?? '').trim();
    if (!name || !body) throw new BadRequestException('Template name and body are required');
    const row = await this.prisma.template.create({
      data: {
        organizationId, name, body,
        subject: input.subject ?? null, channel: input.channel ?? 'sms',
      },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'template.create', entityType: 'Template', entityId: row.id,
    });
    return row;
  }

  // ---------- Suppressions ----------

  listSuppressions(organizationId: string, activeOnly: boolean) {
    return this.prisma.suppression.findMany({
      where: { organizationId, ...(activeOnly ? { isActive: true } : {}) },
      orderBy: { updatedAt: 'desc' },
      take: 500,
    });
  }

  async addSuppression(
    organizationId: string,
    actorUserId: string | null,
    input: { phone: string; reason?: string },
  ) {
    const phone = normalizePhone(input.phone ?? '');
    if (!phone) throw new BadRequestException('Invalid phone number');
    const row = await this.prisma.suppression.upsert({
      where: { organizationId_recipient: { organizationId, recipient: phone } },
      create: {
        organizationId, recipient: phone,
        reason: input.reason ?? 'MANUAL', source: 'MANUAL',
      },
      update: { isActive: true, reason: input.reason ?? 'MANUAL', source: 'MANUAL' },
    });
    await this.prisma.contact.updateMany({
      where: { organizationId, phone },
      data: { consentStatus: ConsentStatus.OPTED_OUT },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'consent.suppress', entityType: 'Suppression', entityId: row.id,
      detail: `phone=${phone}`,
    });
    return row;
  }

  async removeSuppression(organizationId: string, actorUserId: string | null, id: string) {
    const row = await this.prisma.suppression.findFirst({ where: { id, organizationId } });
    if (!row) throw new NotFoundException('Suppression not found');
    const updated = await this.prisma.suppression.update({
      where: { id }, data: { isActive: false },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'consent.unsuppress', entityType: 'Suppression', entityId: id,
    });
    return updated;
  }

  // ---------- Campaigns ----------

  listCampaigns(organizationId: string) {
    return this.prisma.campaign.findMany({
      where: { organizationId },
      orderBy: { createdAt: 'desc' },
      include: { _count: { select: { messages: true } } },
    });
  }

  async getCampaign(organizationId: string, id: string) {
    const row = await this.prisma.campaign.findFirst({
      where: { id, organizationId },
      include: { template: true, group: true, _count: { select: { messages: true } } },
    });
    if (!row) throw new NotFoundException('Campaign not found');
    const byStatus = await this.prisma.message.groupBy({
      by: ['status'],
      where: { organizationId, campaignId: id },
      _count: { _all: true },
    });
    return { ...row, statusBreakdown: byStatus };
  }

  async createCampaign(
    organizationId: string,
    actorUserId: string | null,
    input: {
      name: string;
      templateId?: string | null;
      groupId?: string | null;
      body?: string | null;
      scheduledAt?: string | null;
    },
  ) {
    const name = (input.name ?? '').trim();
    if (!name) throw new BadRequestException('Campaign name is required');
    let templateBody: string | null = null;
    if (input.templateId) {
      const tpl = await this.prisma.template.findFirst({
        where: { id: input.templateId, organizationId },
      });
      if (!tpl) throw new NotFoundException('Template not found');
      templateBody = tpl.body;
    }
    if (input.groupId) {
      const group = await this.prisma.contactGroup.findFirst({
        where: { id: input.groupId, organizationId },
      });
      if (!group) throw new NotFoundException('Contact group not found');
    }
    const bodyText = (input.body ?? '').trim() || templateBody;
    if (!bodyText) throw new BadRequestException('Campaign body or templateId is required');
    const scheduledAt = input.scheduledAt ? new Date(input.scheduledAt) : null;
    if (scheduledAt && Number.isNaN(scheduledAt.getTime())) {
      throw new BadRequestException('Invalid scheduledAt');
    }
    const row = await this.prisma.campaign.create({
      data: {
        organizationId, name,
        templateId: input.templateId ?? null,
        groupId: input.groupId ?? null,
        body: input.templateId ? null : bodyText,
        status: scheduledAt ? CampaignStatus.SCHEDULED : CampaignStatus.DRAFT,
        scheduledAt,
      },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'campaign.create', entityType: 'Campaign', entityId: row.id,
      detail: `scheduledAt=${scheduledAt?.toISOString() ?? 'none'}`,
    });
    return row;
  }

  private renderBody(template: string, contact: { name?: string | null; phone: string; email?: string | null }): string {
    return template
      .replaceAll('{{name}}', contact.name ?? '')
      .replaceAll('{{phone}}', contact.phone)
      .replaceAll('{{email}}', contact.email ?? '');
  }

  /** Launch: create one queued message per eligible contact. Eligibility:
   *  consent != OPTED_OUT and not suppressed — rechecked server-side here and
   *  again in MessagesService.create. Counts are auditable. */
  async launchCampaign(organizationId: string, actorUserId: string | null, id: string) {
    const campaign = await this.prisma.campaign.findFirst({
      where: { id, organizationId },
      include: { template: true },
    });
    if (!campaign) throw new NotFoundException('Campaign not found');
    const launchable: CampaignStatus[] = [CampaignStatus.DRAFT, CampaignStatus.SCHEDULED, CampaignStatus.PAUSED];
    if (!launchable.includes(campaign.status)) {
      throw new BadRequestException(`Campaign in status ${campaign.status} cannot be launched`);
    }
    const alreadyQueued = await this.prisma.message.count({
      where: { organizationId, campaignId: id, status: { not: 'FAILED' } },
    });
    if (alreadyQueued > 0 && campaign.status !== CampaignStatus.PAUSED) {
      throw new BadRequestException('Campaign already has messages');
    }
    const bodyTemplate = campaign.template?.body ?? campaign.body;
    if (!bodyTemplate) throw new BadRequestException('Campaign has no message body');

    const contacts = await this.prisma.contact.findMany({
      where: {
        organizationId,
        ...(campaign.groupId ? { groupId: campaign.groupId } : {}),
        consentStatus: { not: ConsentStatus.OPTED_OUT },
      },
      orderBy: { createdAt: 'asc' },
    });
    const suppressions = await this.prisma.suppression.findMany({
      where: { organizationId, isActive: true },
      select: { recipient: true },
    });
    const suppressedSet = new Set(suppressions.map((s) => s.recipient));

    const usage = await this.messages.usage(organizationId);
    const remainingQuota = usage.monthlyQuotaRemaining;
    const eligible = contacts.filter((c) => !suppressedSet.has(c.phone));
    const toCreate = eligible.slice(0, Math.max(remainingQuota, 0));

    await this.prisma.campaign.update({
      where: { id },
      data: { status: CampaignStatus.RUNNING, startedAt: campaign.startedAt ?? new Date() },
    });

    let created = 0;
    let skippedSuppressed = contacts.length - eligible.length;
    let skippedQuota = eligible.length - toCreate.length;
    for (const contact of toCreate) {
      try {
        await this.messages.create({
          organizationId,
          to: contact.phone,
          body: this.renderBody(bodyTemplate, contact),
          campaignId: id,
          contactId: contact.id,
          actorUserId,
        });
        created++;
      } catch (err) {
        if (err instanceof BadRequestException) skippedSuppressed++;
        else if (err instanceof ForbiddenException) {
          skippedQuota++;
          break;
        } else throw err;
      }
    }

    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'campaign.launch', entityType: 'Campaign', entityId: id,
      detail: `created=${created} skippedSuppressed=${skippedSuppressed} skippedQuota=${skippedQuota} eligible=${eligible.length} totalContacts=${contacts.length}`,
    });
    return {
      campaignId: id,
      created,
      skippedSuppressed,
      skippedQuota,
      eligible: eligible.length,
      totalContacts: contacts.length,
    };
  }

  async pauseCampaign(organizationId: string, actorUserId: string | null, id: string) {
    const campaign = await this.prisma.campaign.findFirst({ where: { id, organizationId } });
    if (!campaign) throw new NotFoundException('Campaign not found');
    if (campaign.status !== CampaignStatus.RUNNING) {
      throw new BadRequestException('Only RUNNING campaigns can be paused');
    }
    const updated = await this.prisma.campaign.update({
      where: { id }, data: { status: CampaignStatus.PAUSED },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'campaign.pause', entityType: 'Campaign', entityId: id,
    });
    return updated;
  }

  async resumeCampaign(organizationId: string, actorUserId: string | null, id: string) {
    const campaign = await this.prisma.campaign.findFirst({ where: { id, organizationId } });
    if (!campaign) throw new NotFoundException('Campaign not found');
    if (campaign.status === CampaignStatus.PAUSED) {
      const updated = await this.prisma.campaign.update({
        where: { id }, data: { status: CampaignStatus.RUNNING },
      });
      // Re-enqueue still-queued messages for assignment.
      const queued = await this.prisma.message.findMany({
        where: { organizationId, campaignId: id, status: 'QUEUED' },
        select: { id: true },
        take: 500,
      });
      for (const q of queued) {
        await this.messages.assignOne(q.id).catch(() => false);
      }
      await this.audit.record({
        organizationId, userId: actorUserId, actorType: 'USER',
        action: 'campaign.resume', entityType: 'Campaign', entityId: id,
      });
      return updated;
    }
    if (campaign.status === CampaignStatus.DRAFT || campaign.status === CampaignStatus.SCHEDULED) {
      return this.launchCampaign(organizationId, actorUserId, id);
    }
    throw new BadRequestException(`Campaign in status ${campaign.status} cannot be resumed`);
  }

  async cancelCampaign(organizationId: string, actorUserId: string | null, id: string) {
    const campaign = await this.prisma.campaign.findFirst({ where: { id, organizationId } });
    if (!campaign) throw new NotFoundException('Campaign not found');
    const finished: CampaignStatus[] = [CampaignStatus.COMPLETED, CampaignStatus.CANCELLED];
    if (finished.includes(campaign.status)) {
      throw new BadRequestException('Campaign already finished');
    }
    await this.prisma.message.updateMany({
      where: { organizationId, campaignId: id, status: 'QUEUED' },
      data: { status: 'FAILED', failedAt: new Date(), errorCode: 'CAMPAIGN_CANCELLED' },
    });
    const updated = await this.prisma.campaign.update({
      where: { id }, data: { status: CampaignStatus.CANCELLED },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'campaign.cancel', entityType: 'Campaign', entityId: id,
    });
    return updated;
  }

  /** Worker tick: launch due scheduled campaigns; complete finished ones. */
  async tick(): Promise<void> {
    const now = new Date();
    const due = await this.prisma.campaign.findMany({
      where: { status: CampaignStatus.SCHEDULED, scheduledAt: { lte: now } },
      take: 20,
    });
    for (const c of due) {
      await this.launchCampaign(c.organizationId, null, c.id).catch(() => undefined);
    }
    const running = await this.prisma.campaign.findMany({
      where: { status: CampaignStatus.RUNNING },
      take: 50,
    });
    for (const c of running) {
      const pending = await this.prisma.message.count({
        where: {
          campaignId: c.id,
          status: { in: ['QUEUED', 'ACCEPTED', 'ASSIGNED', 'SENDING'] },
        },
      });
      const total = await this.prisma.message.count({ where: { campaignId: c.id } });
      if (pending === 0 && total > 0) {
        await this.prisma.campaign.update({
          where: { id: c.id },
          data: { status: CampaignStatus.COMPLETED, completedAt: now },
        });
        await this.webhooks.emit(c.organizationId, 'campaign.completed', {
          campaignId: c.id, name: c.name, total,
        });
        await this.audit.record({
          organizationId: c.organizationId, actorType: 'SYSTEM',
          action: 'campaign.complete', entityType: 'Campaign', entityId: c.id,
          detail: `total=${total}`,
        });
      }
    }
  }
}
