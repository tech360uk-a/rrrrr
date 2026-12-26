import { BadRequestException, Body, Controller, Post } from '@nestjs/common';
import * as crypto from 'crypto';
import { CurrentOrganizationId, CurrentUser } from '../common/auth';
import { estimateSegments, normalizePhone } from '../common/security';
import { WebhooksService } from '../webhooks/webhooks.service';
import { AuditService } from '../audit/audit.service';

const SIM_NOTE = 'SIMULATED — no physical SIM or carrier SMS was sent';

function classifyInbound(body: string): 'OPT_OUT' | 'OPT_IN' | 'HELP' | 'STANDARD' {
  const text = (body ?? '').trim().toUpperCase();
  if (/^(STOP|QUIT|CANCEL|UNSUBSCRIBE)\b/.test(text)) return 'OPT_OUT';
  if (/^(START|UNSTOP|SUBSCRIBE|YES)\b/.test(text)) return 'OPT_IN';
  if (/^(HELP|INFO)\b/.test(text)) return 'HELP';
  return 'STANDARD';
}

/**
 * Interactive SMS Sandbox Simulator (org-scoped, operator-authenticated).
 * Allows operators to test webhook integrations and inbound keyword handling
 * without a physical Android device or carrier SIM. Every event and response
 * is explicitly tagged `simulated: true` so it can never be mistaken for real
 * physical SIM delivery.
 */
@Controller('v1/sandbox')
export class SandboxController {
  constructor(
    private readonly webhooks: WebhooksService,
    private readonly audit: AuditService,
  ) {}

  @Post('outbound')
  async simulateOutbound(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Body()
    body: {
      to: string;
      message: string;
      outcome?: 'DELIVERED' | 'SENT' | 'FAILED';
      dispatchWebhooks?: boolean;
      errorCode?: string;
    },
  ) {
    const to = normalizePhone(body?.to ?? '');
    if (!to) throw new BadRequestException('Invalid recipient phone number (E.164 expected)');
    const text = (body?.message ?? '').trim();
    if (!text) throw new BadRequestException('Message body is required');
    if (text.length > 5000) throw new BadRequestException('Message body too long');

    const outcome =
      body?.outcome === 'SENT' || body?.outcome === 'FAILED' ? body.outcome : 'DELIVERED';
    const messageId = `sim_out_${crypto.randomBytes(8).toString('hex')}`;
    const dispatchWebhooks = body?.dispatchWebhooks !== false;
    const baseTime = Date.now();
    const segments = estimateSegments(text);

    const sequence: Array<{ status: string; event: string; errorCode?: string }> =
      outcome === 'FAILED'
        ? [
            { status: 'ACCEPTED', event: 'message.accepted' },
            { status: 'SENDING', event: 'message.sending' },
            {
              status: 'FAILED',
              event: 'message.failed',
              errorCode: (body?.errorCode ?? 'SIMULATED_ERROR').slice(0, 64),
            },
          ]
        : outcome === 'SENT'
          ? [
              { status: 'ACCEPTED', event: 'message.accepted' },
              { status: 'SENDING', event: 'message.sending' },
              { status: 'SENT', event: 'message.sent' },
            ]
          : [
              { status: 'ACCEPTED', event: 'message.accepted' },
              { status: 'SENDING', event: 'message.sending' },
              { status: 'SENT', event: 'message.sent' },
              { status: 'DELIVERED', event: 'message.delivered' },
            ];

    const timeline: Array<{
      step: number;
      status: string;
      event: string;
      timestamp: string;
      webhookQueued: boolean;
      errorCode?: string;
    }> = [];

    for (let i = 0; i < sequence.length; i += 1) {
      const item = sequence[i];
      if (dispatchWebhooks) {
        await this.webhooks.emit(orgId, item.event, {
          messageId,
          to,
          status: item.status,
          segmentCount: segments,
          simulated: true,
          note: SIM_NOTE,
          ...(item.errorCode ? { errorCode: item.errorCode } : {}),
        });
      }
      timeline.push({
        step: i + 1,
        status: item.status,
        event: item.event,
        timestamp: new Date(baseTime + i * 750).toISOString(),
        webhookQueued: dispatchWebhooks,
        ...(item.errorCode ? { errorCode: item.errorCode } : {}),
      });
    }

    await this.audit.record({
      organizationId: orgId,
      userId: user?.id ?? null,
      actorType: 'USER',
      action: 'sandbox.outbound_simulated',
      entityType: 'SandboxMessage',
      entityId: messageId,
      detail: `SIMULATED to=${to} outcome=${outcome} webhooks=${dispatchWebhooks}`,
    });

    return {
      ok: true,
      simulated: true,
      note: SIM_NOTE,
      messageId,
      to,
      body: text,
      segmentCount: segments,
      finalStatus: outcome,
      timeline,
    };
  }

  @Post('inbound')
  async simulateInbound(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Body()
    body: {
      from: string;
      message: string;
      dispatchWebhooks?: boolean;
    },
  ) {
    const from = normalizePhone(body?.from ?? '');
    if (!from) throw new BadRequestException('Invalid sender phone number (E.164 expected)');
    const text = (body?.message ?? '').trim();
    if (!text) throw new BadRequestException('Message body is required');
    if (text.length > 5000) throw new BadRequestException('Message body too long');

    const classification = classifyInbound(text);
    const messageId = `sim_in_${crypto.randomBytes(8).toString('hex')}`;
    const dispatchWebhooks = body?.dispatchWebhooks !== false;
    const receivedAt = new Date().toISOString();

    if (dispatchWebhooks) {
      await this.webhooks.emit(orgId, 'message.received', {
        messageId,
        from,
        body: text,
        classification,
        simulated: true,
        note: SIM_NOTE,
      });
    }

    await this.audit.record({
      organizationId: orgId,
      userId: user?.id ?? null,
      actorType: 'USER',
      action: 'sandbox.inbound_simulated',
      entityType: 'SandboxMessage',
      entityId: messageId,
      detail: `SIMULATED from=${from} classification=${classification} webhooks=${dispatchWebhooks}`,
    });

    return {
      ok: true,
      simulated: true,
      note: SIM_NOTE,
      messageId,
      from,
      body: text,
      classification,
      wouldSuppress: classification === 'OPT_OUT',
      wouldUnsuppress: classification === 'OPT_IN',
      webhookQueued: dispatchWebhooks,
      receivedAt,
    };
  }
}
