import { BadRequestException, Injectable, NotFoundException } from '@nestjs/common';
import * as nodemailer from 'nodemailer';
import { PrismaService } from '../prisma/prisma.service';
import { EncryptionVault } from '../common/security';
import { QueuesService } from '../queues/queues.service';
import { AuditService } from '../audit/audit.service';

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

@Injectable()
export class EmailService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly vault: EncryptionVault,
    private readonly queues: QueuesService,
    private readonly audit: AuditService,
  ) {}

  async queue(input: {
    organizationId: string;
    to: string;
    subject: string;
    text: string;
    html?: string | null;
    actorUserId?: string | null;
    actorType?: 'USER' | 'API_KEY';
  }) {
    const to = (input.to ?? '').trim();
    if (!EMAIL_RE.test(to)) throw new BadRequestException('Invalid email address');
    if (!(input.subject ?? '').trim()) throw new BadRequestException('Subject is required');
    if (!(input.text ?? '').trim() && !input.html) throw new BadRequestException('Body is required');
    const row = await this.prisma.emailMessage.create({
      data: {
        organizationId: input.organizationId,
        to,
        subject: input.subject,
        text: input.text ?? '',
        html: input.html ?? null,
      },
    });
    await this.queues.enqueueEmail(row.id);
    await this.audit.record({
      organizationId: input.organizationId,
      userId: input.actorUserId ?? null,
      actorType: input.actorType ?? 'USER',
      action: 'email.queue',
      entityType: 'EmailMessage',
      entityId: row.id,
      detail: `to=${to}`,
    });
    return row;
  }

  list(organizationId: string, take: number, skip: number) {
    return this.prisma.emailMessage.findMany({
      where: { organizationId },
      orderBy: { createdAt: 'desc' },
      take, skip,
    });
  }

  /** Worker entry: deliver one queued email via admin-configured SMTP. */
  async sendNow(emailMessageId: string): Promise<boolean> {
    const msg = await this.prisma.emailMessage.findUnique({ where: { id: emailMessageId } });
    if (!msg || msg.status === 'SENT') return false;
    const settings = await this.prisma.smtpSettings.findUnique({ where: { id: 'singleton' } });
    if (!settings?.host) {
      await this.prisma.emailMessage.update({
        where: { id: msg.id },
        data: { status: 'FAILED', errorMessage: 'SMTP is not configured by the administrator' },
      });
      return false;
    }
    try {
      let password: string | undefined;
      if (settings.passwordEnc) {
        try { password = this.vault.decrypt(settings.passwordEnc); } catch { password = undefined; }
      }
      const transport = nodemailer.createTransport({
        host: settings.host,
        port: settings.port,
        secure: settings.port === 465,
        auth: settings.username ? { user: settings.username, pass: password ?? '' } : undefined,
        tls: settings.useTls ? { rejectUnauthorized: true } : undefined,
      });
      await transport.sendMail({
        from: settings.fromEmail
          ? (settings.fromName ? `${settings.fromName} <${settings.fromEmail}>` : settings.fromEmail)
          : undefined,
        to: msg.to,
        subject: msg.subject,
        text: msg.text,
        html: msg.html ?? undefined,
      });
      await this.prisma.emailMessage.update({
        where: { id: msg.id },
        data: { status: 'SENT', sentAt: new Date(), errorMessage: null },
      });
      return true;
    } catch (err) {
      await this.prisma.emailMessage.update({
        where: { id: msg.id },
        data: {
          status: 'FAILED',
          errorMessage: err instanceof Error ? err.message.slice(0, 500) : 'SMTP send failed',
        },
      });
      return false;
    }
  }
}
