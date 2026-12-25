import {
  BadRequestException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { PrismaService } from '../prisma/prisma.service';
import { EncryptionVault, hmacSha256Hex, isValidHttpsUrl, randomHex } from '../common/security';
import { QueuesService } from '../queues/queues.service';
import { AuditService } from '../audit/audit.service';

export const WEBHOOK_EVENTS = [
  'message.accepted',
  'message.assigned',
  'message.sending',
  'message.sent',
  'message.delivered',
  'message.unknown',
  'message.failed',
  'message.received',
  'device.online',
  'device.offline',
  'campaign.completed',
  'otp.verified',
] as const;

@Injectable()
export class WebhooksService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly vault: EncryptionVault,
    private readonly queues: QueuesService,
    private readonly audit: AuditService,
  ) {}

  private validateEvents(events: string[]): string[] {
    const clean = [...new Set((events ?? []).map((e) => String(e).trim()).filter(Boolean))];
    if (!clean.length) throw new BadRequestException('At least one event is required');
    const invalid = clean.filter(
      (e) => e !== '*' && !(WEBHOOK_EVENTS as readonly string[]).includes(e),
    );
    if (invalid.length) throw new BadRequestException(`Unknown event(s): ${invalid.join(', ')}`);
    return clean;
  }

  async create(
    organizationId: string,
    actorUserId: string | null,
    input: { name: string; url: string; events: string[] },
  ) {
    const name = (input.name ?? '').trim();
    const url = (input.url ?? '').trim();
    if (!name) throw new BadRequestException('Webhook name is required');
    if (!isValidHttpsUrl(url)) {
      throw new BadRequestException('Webhook URL must be a valid HTTPS URL without embedded credentials');
    }
    const events = this.validateEvents(input.events);
    const secret = randomHex(32);
    const row = await this.prisma.webhook.create({
      data: { organizationId, name, url, secretEnc: this.vault.encrypt(secret), events },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'webhook.create', entityType: 'Webhook', entityId: row.id,
      detail: `url=${url} events=${events.join(',')}`,
    });
    // Signing secret returned exactly once.
    return { ...row, secret };
  }

  list(organizationId: string) {
    return this.prisma.webhook.findMany({
      where: { organizationId },
      orderBy: { createdAt: 'desc' },
      select: {
        id: true, name: true, url: true, events: true, isActive: true,
        createdAt: true, updatedAt: true,
        _count: { select: { deliveries: true } },
      },
    });
  }

  async getOne(organizationId: string, id: string) {
    const row = await this.prisma.webhook.findFirst({ where: { id, organizationId } });
    if (!row) throw new NotFoundException('Webhook not found');
    const { secretEnc: _s, ...safe } = row;
    return safe;
  }

  async update(
    organizationId: string,
    actorUserId: string | null,
    id: string,
    input: { name?: string; url?: string; events?: string[]; isActive?: boolean },
  ) {
    const existing = await this.prisma.webhook.findFirst({ where: { id, organizationId } });
    if (!existing) throw new NotFoundException('Webhook not found');
    const data: Record<string, unknown> = {};
    if (input.name !== undefined) data.name = input.name.trim();
    if (input.url !== undefined) {
      if (!isValidHttpsUrl(input.url)) {
        throw new BadRequestException('Webhook URL must be a valid HTTPS URL without embedded credentials');
      }
      data.url = input.url.trim();
    }
    if (input.events !== undefined) data.events = this.validateEvents(input.events);
    if (input.isActive !== undefined) data.isActive = input.isActive;
    const updated = await this.prisma.webhook.update({ where: { id }, data });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'webhook.update', entityType: 'Webhook', entityId: id,
    });
    const { secretEnc: _s, ...safe } = updated;
    return safe;
  }

  async remove(organizationId: string, actorUserId: string | null, id: string) {
    const existing = await this.prisma.webhook.findFirst({ where: { id, organizationId } });
    if (!existing) throw new NotFoundException('Webhook not found');
    await this.prisma.webhook.delete({ where: { id } });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'webhook.delete', entityType: 'Webhook', entityId: id,
    });
    return { ok: true };
  }

  listDeliveries(organizationId: string, webhookId: string) {
    return this.prisma.webhookDelivery.findMany({
      where: { webhookId, webhook: { organizationId } },
      orderBy: { attemptedAt: 'desc' },
      take: 100,
    });
  }

  /** Fan out an event to subscribed webhooks (delivery runs in the worker). */
  async emit(organizationId: string, eventType: string, payload: Record<string, unknown>) {
    const hooks = await this.prisma.webhook.findMany({
      where: { organizationId, isActive: true },
    });
    const payloadJson = JSON.stringify({ event: eventType, timestamp: new Date().toISOString(), data: payload });
    for (const hook of hooks) {
      if (!hook.events.includes('*') && !hook.events.includes(eventType)) continue;
      await this.queues.enqueueWebhook(hook.id, eventType, payloadJson, 1);
    }
  }

  /** Deliver one attempt (called by the worker). Retries transport/5xx via
   *  delayed re-enqueue, max 3 attempts; every attempt records a row. */
  async deliverAttempt(
    webhookId: string,
    eventType: string,
    payload: string,
    attempt: number,
  ): Promise<{ success: boolean; httpStatus: number | null }> {
    const hook = await this.prisma.webhook.findUnique({ where: { id: webhookId } });
    if (!hook || !hook.isActive) return { success: false, httpStatus: null };
    const secret = hook.secretEnc ? safeDecrypt(this.vault, hook.secretEnc) : '';
    const signature = secret ? hmacSha256Hex(secret, payload) : '';
    let httpStatus: number | null = null;
    let success = false;
    let note: string | undefined;
    try {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 10_000);
      let res: Response;
      try {
        res = await fetch(hook.url, {
          method: 'POST',
          headers: {
            'content-type': 'application/json',
            'x-alo-event': eventType,
            'x-alo-signature': `sha256=${signature}`,
            'x-alo-attempt': String(attempt),
          },
          body: payload,
          signal: controller.signal,
        });
      } finally {
        clearTimeout(timer);
      }
      httpStatus = res.status;
      success = res.status >= 200 && res.status < 300;
      note = `HTTP ${res.status}`;
    } catch (err) {
      note = `Transport failure: ${err instanceof Error ? err.message : 'unknown'}`;
    }
    await this.prisma.webhookDelivery.create({
      data: { webhookId, eventType, payload, httpStatus, success, attempt, responseNote: note },
    });
    const retryable = httpStatus === null || (httpStatus !== null && httpStatus >= 500);
    if (!success && retryable && attempt < 3) {
      await this.queues.enqueueWebhook(webhookId, eventType, payload, attempt + 1, attempt * 2000);
    }
    return { success, httpStatus };
  }
}

function safeDecrypt(vault: EncryptionVault, enc: string): string {
  try {
    return vault.decrypt(enc);
  } catch {
    return '';
  }
}
