import {
  BadRequestException,
  ForbiddenException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { MessageStatus, Prisma } from '@prisma/client';
import { PrismaClientKnownRequestError } from '@prisma/client/runtime/library';
import { PrismaService } from '../prisma/prisma.service';
import {
  estimateSegments,
  normalizePhone,
} from '../common/security';
import { QueuesService } from '../queues/queues.service';
import { AuditService } from '../audit/audit.service';
import { WebhooksService } from '../webhooks/webhooks.service';

const STATUS_RANK: Record<MessageStatus, number> = {
  ACCEPTED: 1,
  QUEUED: 0,
  ASSIGNED: 2,
  SENDING: 3,
  SENT: 4,
  DELIVERED: 5,
  UNKNOWN: 3,
  FAILED: 3,
};

const API_STATUS_MAP: Record<string, MessageStatus> = {
  queued: 'QUEUED',
  accepted: 'ACCEPTED',
  submitted: 'SENDING',
  in_flight: 'SENDING',
  assigned: 'ASSIGNED',
  sending: 'SENDING',
  sent: 'SENT',
  delivered: 'DELIVERED',
  failed: 'FAILED',
  unknown: 'UNKNOWN',
  rate_limited: 'QUEUED',
};

const TERMINAL: MessageStatus[] = ['DELIVERED', 'FAILED', 'UNKNOWN'];

@Injectable()
export class MessagesService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly queues: QueuesService,
    private readonly audit: AuditService,
    private readonly webhooks: WebhooksService,
  ) {}

  private async assertQuota(organizationId: string, kind: 'SMS' | 'OTP') {
    const org = await this.prisma.organization.findUnique({
      where: { id: organizationId },
      include: { plan: true },
    });
    if (!org) throw new NotFoundException('Organization not found');
    const quota = kind === 'OTP' ? null : (org.plan?.monthlySmsQuota ?? 1000);
    if (quota === null) return;
    const monthStart = new Date();
    monthStart.setDate(1);
    monthStart.setHours(0, 0, 0, 0);
    const used = await this.prisma.message.count({
      where: { organizationId, kind: 'SMS', createdAt: { gte: monthStart } },
    });
    if (used >= quota) {
      throw new ForbiddenException('Monthly SMS quota exceeded for this plan');
    }
  }

  async isSuppressed(organizationId: string, phoneE164: string): Promise<boolean> {
    const row = await this.prisma.suppression.findUnique({
      where: { organizationId_recipient: { organizationId, recipient: phoneE164 } },
    });
    return !!row?.isActive;
  }

  async create(input: {
    organizationId: string;
    to: string;
    body: string;
    kind?: 'SMS' | 'OTP';
    idempotencyKey?: string | null;
    preferredDeviceId?: string | null;
    campaignId?: string | null;
    contactId?: string | null;
    createdByApiKeyId?: string | null;
    actorUserId?: string | null;
    skipSuppressionCheck?: boolean;
    skipQuotaCheck?: boolean;
  }) {
    const to = normalizePhone(input.to);
    if (!to) throw new BadRequestException('Invalid recipient phone number (E.164 expected)');
    const body = (input.body ?? '').trim();
    if (!body) throw new BadRequestException('Message body is required');
    if (body.length > 5000) throw new BadRequestException('Message body too long');

    if (input.idempotencyKey) {
      const existing = await this.prisma.message.findUnique({
        where: {
          organizationId_idempotencyKey: {
            organizationId: input.organizationId,
            idempotencyKey: input.idempotencyKey,
          },
        },
      });
      if (existing) return existing;
    }

    if (!input.skipSuppressionCheck && (await this.isSuppressed(input.organizationId, to))) {
      await this.audit.record({
        organizationId: input.organizationId,
        userId: input.actorUserId ?? null,
        actorType: input.createdByApiKeyId ? 'API_KEY' : 'USER',
        action: 'message.suppressed',
        entityType: 'Message',
        detail: `to=${to}`,
      });
      throw new BadRequestException('Recipient has opted out (suppressed)');
    }
    if (!input.skipQuotaCheck) {
      await this.assertQuota(input.organizationId, input.kind ?? 'SMS');
    }

    // Preferred device (public API): assign immediately when that device is
    // online and active in this org; otherwise stay QUEUED for any device.
    let assignedDeviceId: string | null = null;
    let status: MessageStatus = 'QUEUED';
    if (input.preferredDeviceId) {
      const dev = await this.prisma.device.findFirst({
        where: { id: input.preferredDeviceId, organizationId: input.organizationId, status: 'ACTIVE' },
      });
      if (dev) {
        assignedDeviceId = dev.id;
        status = 'ASSIGNED';
      }
    }

    const created = await this.prisma.message.create({
      data: {
        organizationId: input.organizationId,
        kind: input.kind ?? 'SMS',
        status,
        to,
        body,
        segmentCount: estimateSegments(body),
        assignedDeviceId,
        assignedAt: assignedDeviceId ? new Date() : null,
        idempotencyKey: input.idempotencyKey ?? null,
        campaignId: input.campaignId ?? null,
        contactId: input.contactId ?? null,
        createdByApiKeyId: input.createdByApiKeyId ?? null,
      },
    }).catch(async (err: unknown) => {
      // Idempotency race: another request created the same key first.
      if (input.idempotencyKey && err instanceof PrismaClientKnownRequestError && err.code === 'P2002') {
        const existing = await this.prisma.message.findUnique({
          where: {
            organizationId_idempotencyKey: {
              organizationId: input.organizationId,
              idempotencyKey: input.idempotencyKey,
            },
          },
        });
        if (existing) return existing;
      }
      throw err;
    });

    if (created.status === 'QUEUED') {
      await this.queues.enqueueAssign(created.id);
    }
    await this.webhooks.emit(input.organizationId, 'message.accepted', {
      messageId: created.id, to: created.to, status: created.status,
    });
    return created;
  }

  list(
    organizationId: string,
    filter: { status?: string; campaignId?: string; search?: string; take: number; skip: number },
  ) {
    const where: Prisma.MessageWhereInput = { organizationId };
    if (filter.status) {
      const byApi = API_STATUS_MAP[filter.status.toLowerCase()];
      const upper = filter.status.toUpperCase();
      const byName = (Object.values(MessageStatus) as string[]).includes(upper)
        ? (upper as MessageStatus)
        : undefined;
      const mapped = byApi ?? byName;
      if (mapped) where.status = mapped;
    }
    if (filter.campaignId) where.campaignId = filter.campaignId;
    if (filter.search) {
      where.OR = [
        { to: { contains: filter.search } },
        { body: { contains: filter.search, mode: 'insensitive' } },
      ];
    }
    return this.prisma.message.findMany({
      where,
      orderBy: { createdAt: 'desc' },
      take: filter.take,
      skip: filter.skip,
      include: { device: { select: { id: true, name: true } }, campaign: { select: { id: true, name: true } } },
    });
  }

  async getOne(organizationId: string, id: string) {
    const row = await this.prisma.message.findFirst({ where: { id, organizationId } });
    if (!row) throw new NotFoundException('Message not found');
    return row;
  }

  /** Assign QUEUED messages to a polling device (called on device poll and by
   *  the worker). Campaign-paused/cancelled messages are excluded. */
  async assignToDevice(organizationId: string, deviceId: string, limit: number) {
    const candidates = await this.prisma.message.findMany({
      where: {
        organizationId,
        status: 'QUEUED',
        OR: [
          { campaignId: null },
          { campaign: { status: { in: ['RUNNING', 'SCHEDULED'] } } },
        ],
      },
      orderBy: [{ createdAt: 'asc' }],
      take: Math.min(Math.max(limit, 1), 50),
    });
    const assigned: string[] = [];
    for (const msg of candidates) {
      const updated = await this.prisma.message.updateMany({
        where: { id: msg.id, organizationId, status: 'QUEUED' },
        data: { status: 'ASSIGNED', assignedDeviceId: deviceId, assignedAt: new Date() },
      });
      if (updated.count === 1) assigned.push(msg.id);
    }
    if (assigned.length) {
      await this.webhooks.emit(organizationId, 'message.assigned', {
        deviceId, messageIds: assigned,
      });
    }
    return assigned.length;
  }

  /** Worker entry: try to place one message on any online ACTIVE device. */
  async assignOne(messageId: string): Promise<boolean> {
    const msg = await this.prisma.message.findUnique({ where: { id: messageId } });
    if (!msg || msg.status !== 'QUEUED') return false;
    if (msg.campaignId) {
      const campaign = await this.prisma.campaign.findUnique({ where: { id: msg.campaignId } });
      if (campaign && (campaign.status === 'PAUSED' || campaign.status === 'CANCELLED')) {
        return false;
      }
    }
    const fiveMinutesAgo = new Date(Date.now() - 5 * 60_000);
    const devices = await this.prisma.device.findMany({
      where: {
        organizationId: msg.organizationId,
        status: 'ACTIVE',
        lastHeartbeatAt: { gte: fiveMinutesAgo },
      },
      orderBy: { lastHeartbeatAt: 'desc' },
      take: 5,
    });
    for (const dev of devices) {
      const updated = await this.prisma.message.updateMany({
        where: { id: msg.id, status: 'QUEUED' },
        data: { status: 'ASSIGNED', assignedDeviceId: dev.id, assignedAt: new Date() },
      });
      if (updated.count === 1) {
        await this.webhooks.emit(msg.organizationId, 'message.assigned', {
          messageId: msg.id, deviceId: dev.id,
        });
        return true;
      }
    }
    return false;
  }

  /** Poll for a device: returns its ASSIGNED (and newly assigned) jobs. */
  async pollForDevice(organizationId: string, deviceId: string, limit: number) {
    await this.assignToDevice(organizationId, deviceId, limit);
    const jobs = await this.prisma.message.findMany({
      where: { organizationId, assignedDeviceId: deviceId, status: 'ASSIGNED' },
      orderBy: { createdAt: 'asc' },
      take: Math.min(Math.max(limit, 1), 50),
    });
    return jobs.map((m) => ({
      jobId: m.id,
      idempotencyKey: m.idempotencyKey ?? undefined,
      to: m.to,
      message: m.body,
      simSlot: undefined as number | undefined,
      subscriptionId: undefined as number | undefined,
      priority: 5,
      scheduledAt: m.createdAt.getTime(),
      maxRetries: 3,
      campaignId: m.campaignId ?? undefined,
    }));
  }

  /** Apply a device-reported status. Monotonic: never regresses a terminal or
   *  later-rank state (except FAILED/UNKNOWN may follow SENT). */
  async applyDeviceStatus(input: {
    organizationId: string;
    deviceId: string;
    jobId: string;
    statusApiValue: string;
    segmentCount?: number;
    errorCode?: string | null;
    errorMessage?: string | null;
  }) {
    const next = API_STATUS_MAP[input.statusApiValue.toLowerCase()];
    if (!next) throw new BadRequestException(`Unknown status: ${input.statusApiValue}`);
    const msg = await this.prisma.message.findFirst({
      where: { id: input.jobId, organizationId: input.organizationId },
    });
    if (!msg) throw new NotFoundException('Message not found');
    if (msg.assignedDeviceId && msg.assignedDeviceId !== input.deviceId) {
      // Status from a different device than assigned: still record if the
      // message is unassigned, else reject to avoid cross-device spoofing.
      throw new ForbiddenException('Message is assigned to another device');
    }
    const now = new Date();
    const data: Prisma.MessageUpdateInput = { status: next };
    if (next === 'SENDING' && !msg.submittedAt) data.submittedAt = now;
    if (next === 'SENT') data.sentAt = now;
    if (next === 'DELIVERED') data.deliveredAt = now;
    if (next === 'FAILED') {
      data.failedAt = now;
      data.errorCode = input.errorCode ?? 'SEND_FAILED';
      data.errorMessage = input.errorMessage ?? null;
    }
    if (next === 'UNKNOWN') {
      data.errorCode = input.errorCode ?? 'DELIVERY_UNKNOWN';
      if (input.errorMessage) data.errorMessage = input.errorMessage;
    }
    if (input.segmentCount) data.segmentCount = input.segmentCount;

    const regresses =
      TERMINAL.includes(msg.status) ||
      (STATUS_RANK[next] < STATUS_RANK[msg.status] &&
        !(msg.status === 'SENT' && (next === 'FAILED' || next === 'UNKNOWN')));
    if (regresses && msg.status !== next) {
      return msg; // idempotent no-op: stale report
    }
    const updated = await this.prisma.message.update({ where: { id: msg.id }, data });
    const eventMap: Partial<Record<MessageStatus, string>> = {
      SENDING: 'message.sending',
      SENT: 'message.sent',
      DELIVERED: 'message.delivered',
      UNKNOWN: 'message.unknown',
      FAILED: 'message.failed',
    };
    const event = eventMap[next];
    if (event) {
      await this.webhooks.emit(input.organizationId, event, {
        messageId: updated.id, to: updated.to, status: next,
        errorCode: updated.errorCode ?? undefined,
      });
    }
    return updated;
  }

  /** Record an inbound SMS from a device; classify and apply consent changes. */
  async recordInbound(input: {
    organizationId: string;
    deviceId: string;
    messageId: string;
    from: string;
    body: string;
    subscriptionId?: number | null;
    slotIndex?: number | null;
    receivedAt: number;
  }) {
    const existing = await this.prisma.inboundMessage.findUnique({
      where: { deviceId_messageId: { deviceId: input.deviceId, messageId: input.messageId } },
    });
    if (existing) return { inbound: existing, duplicate: true };

    const text = (input.body ?? '').trim().toUpperCase();
    let classification = 'STANDARD';
    if (/^(STOP|QUIT|CANCEL|UNSUBSCRIBE)\b/.test(text)) classification = 'OPT_OUT';
    else if (/^(START|UNSTOP|SUBSCRIBE|YES)\b/.test(text)) classification = 'OPT_IN';
    else if (/^(HELP|INFO)\b/.test(text)) classification = 'HELP';

    const from = normalizePhone(input.from) ?? input.from;
    const inbound = await this.prisma.inboundMessage.create({
      data: {
        organizationId: input.organizationId,
        deviceId: input.deviceId,
        messageId: input.messageId,
        from,
        body: input.body,
        subscriptionId: input.subscriptionId ?? null,
        slotIndex: input.slotIndex ?? null,
        receivedAt: new Date(input.receivedAt),
        classification,
      },
    });

    if (classification === 'OPT_OUT' && normalizePhone(input.from)) {
      const phone = normalizePhone(input.from) as string;
      await this.prisma.suppression.upsert({
        where: { organizationId_recipient: { organizationId: input.organizationId, recipient: phone } },
        create: { organizationId: input.organizationId, recipient: phone, reason: 'STOP', source: 'INBOUND_SMS' },
        update: { isActive: true, reason: 'STOP', source: 'INBOUND_SMS' },
      });
      await this.prisma.contact.updateMany({
        where: { organizationId: input.organizationId, phone },
        data: { consentStatus: 'OPTED_OUT', consentNote: 'STOP received via device' },
      });
      await this.audit.record({
        organizationId: input.organizationId, actorType: 'DEVICE',
        action: 'consent.opt_out', entityType: 'InboundMessage', entityId: inbound.id,
        detail: `from=${phone}`,
      });
    } else if (classification === 'OPT_IN' && normalizePhone(input.from)) {
      const phone = normalizePhone(input.from) as string;
      await this.prisma.suppression.updateMany({
        where: { organizationId: input.organizationId, recipient: phone },
        data: { isActive: false },
      });
      await this.prisma.contact.updateMany({
        where: { organizationId: input.organizationId, phone },
        data: { consentStatus: 'OPTED_IN', consentNote: 'START received via device' },
      });
      await this.audit.record({
        organizationId: input.organizationId, actorType: 'DEVICE',
        action: 'consent.opt_in', entityType: 'InboundMessage', entityId: inbound.id,
        detail: `from=${phone}`,
      });
    }

    await this.webhooks.emit(input.organizationId, 'message.received', {
      messageId: inbound.id, from: inbound.from, classification,
    });
    return { inbound, duplicate: false };
  }

  listInbound(organizationId: string, take: number, skip: number) {
    return this.prisma.inboundMessage.findMany({
      where: { organizationId },
      orderBy: { receivedAt: 'desc' },
      take, skip,
      include: { device: { select: { id: true, name: true } } },
    });
  }

  async cancelQueued(
    organizationId: string,
    messageIds: string[],
    actorUserId: string | null,
  ): Promise<number> {
    const res = await this.prisma.message.updateMany({
      where: { organizationId, id: { in: messageIds }, status: { in: ['QUEUED', 'ACCEPTED'] } },
      data: { status: 'FAILED', failedAt: new Date(), errorCode: 'CANCELLED_BY_OPERATOR' },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'message.cancel', entityType: 'Message',
      detail: `count=${res.count}`,
    });
    return res.count;
  }

  async usage(organizationId: string) {
    const org = await this.prisma.organization.findUnique({
      where: { id: organizationId },
      include: { plan: true },
    });
    const monthStart = new Date();
    monthStart.setDate(1);
    monthStart.setHours(0, 0, 0, 0);
    const [smsMonth, emailMonth, otpMonth, apiRequests] = await Promise.all([
      this.prisma.message.count({ where: { organizationId, kind: 'SMS', createdAt: { gte: monthStart } } }),
      this.prisma.emailMessage.count({ where: { organizationId, createdAt: { gte: monthStart } } }),
      this.prisma.message.count({ where: { organizationId, kind: 'OTP', createdAt: { gte: monthStart } } }),
      this.prisma.apiKey.aggregate({
        where: { organizationId },
        _sum: { requestCount: true },
      }),
    ]);
    const quota = org?.plan?.monthlySmsQuota ?? 1000;
    return {
      ok: true,
      smsCount: smsMonth,
      emailCount: emailMonth,
      whatsappCount: 0,
      otpCount: otpMonth,
      apiRequests: apiRequests._sum.requestCount ?? 0,
      monthlyQuotaRemaining: Math.max(0, quota - smsMonth),
      monthlyQuota: quota,
      plan: org?.plan?.name ?? 'FREE',
    };
  }

  statsByStatus(organizationId: string) {
    return this.prisma.message.groupBy({
      by: ['status'],
      where: { organizationId },
      _count: { _all: true },
    });
  }
}
