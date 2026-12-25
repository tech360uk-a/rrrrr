import {
  BadRequestException,
  HttpException,
  HttpStatus,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import * as crypto from 'crypto';
import { OtpStatus } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import {
  constantTimeEqual, maskEmail, maskPhone, normalizePhone, sha256Hex,
} from '../common/security';
import { RateLimitService } from '../common/rate-limit';
import { AuditService } from '../audit/audit.service';
import { MessagesService } from '../messages/messages.service';
import { EmailService } from '../email/email.service';

const OTP_TTL_MS = 10 * 60_000;
const MAX_ATTEMPTS = 5;
const RECIPIENT_COOLDOWN_MS = 30_000;

@Injectable()
export class OtpService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly rateLimit: RateLimitService,
    private readonly audit: AuditService,
    private readonly messages: MessagesService,
    private readonly email: EmailService,
  ) {}

  private recipientKey(channel: string, recipient: string): string {
    return sha256Hex(`${channel}:${recipient}`).slice(0, 32);
  }

  async send(input: {
    organizationId: string;
    recipient: string;
    channel?: string;
    length?: number;
    actorType?: 'API_KEY' | 'USER';
    actorUserId?: string | null;
  }) {
    const channel = (input.channel ?? 'sms').toLowerCase();
    if (channel !== 'sms' && channel !== 'email') {
      throw new BadRequestException('channel must be sms or email');
    }
    const length = Math.min(Math.max(input.length ?? 6, 4), 8);
    let recipient: string;
    if (channel === 'sms') {
      const phone = normalizePhone(input.recipient ?? '');
      if (!phone) throw new BadRequestException('Invalid SMS recipient (E.164 expected)');
      recipient = phone;
    } else {
      recipient = (input.recipient ?? '').trim().toLowerCase();
      if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(recipient)) {
        throw new BadRequestException('Invalid email recipient');
      }
    }

    const rKey = this.recipientKey(channel, recipient);
    const now = Date.now();
    const last = await this.prisma.otpChallenge.findFirst({
      where: { organizationId: input.organizationId, recipient, channel },
      orderBy: { createdAt: 'desc' },
      select: { createdAt: true },
    });
    if (last && now - last.createdAt.getTime() < RECIPIENT_COOLDOWN_MS) {
      throw new HttpException('Please wait before requesting another code', HttpStatus.TOO_MANY_REQUESTS);
    }
    if (!this.rateLimit.tryAcquire(`otp:recipient:${rKey}`, 5, 3600_000)) {
      throw new HttpException('Too many codes requested for this recipient', HttpStatus.TOO_MANY_REQUESTS);
    }
    if (!this.rateLimit.tryAcquire(`otp:org:${input.organizationId}`, 100, 3600_000)) {
      throw new HttpException('Organization OTP rate limit exceeded', HttpStatus.TOO_MANY_REQUESTS);
    }

    const code = String(crypto.randomInt(10 ** (length - 1), 10 ** length)).padStart(length, '0');
    const challenge = await this.prisma.otpChallenge.create({
      data: {
        organizationId: input.organizationId,
        recipient,
        channel,
        codeHash: 'pending',
        maxAttempts: MAX_ATTEMPTS,
        status: OtpStatus.DISPATCHED,
        expiresAt: new Date(now + OTP_TTL_MS),
      },
    });
    await this.prisma.otpChallenge.update({
      where: { id: challenge.id },
      data: { codeHash: sha256Hex(`${challenge.id}:${code}`) },
    });

    let messageId: string | null = null;
    if (channel === 'sms') {
      const sms = await this.messages.create({
        organizationId: input.organizationId,
        to: recipient,
        body: `Your verification code is ${code}. It expires in 10 minutes.`,
        kind: 'OTP',
        skipSuppressionCheck: true,
        skipQuotaCheck: true,
      });
      messageId = sms.id;
      await this.prisma.otpChallenge.update({
        where: { id: challenge.id },
        data: { messageId },
      });
    } else {
      await this.email.queue({
        organizationId: input.organizationId,
        to: recipient,
        subject: 'Your verification code',
        text: `Your verification code is ${code}. It expires in 10 minutes.`,
        actorType: input.actorType ?? 'API_KEY',
        actorUserId: input.actorUserId ?? null,
      });
    }

    await this.audit.record({
      organizationId: input.organizationId,
      userId: input.actorUserId ?? null,
      actorType: input.actorType ?? 'API_KEY',
      action: 'otp.send',
      entityType: 'OtpChallenge',
      entityId: challenge.id,
      detail: `channel=${channel} recipient=${channel === 'sms' ? maskPhone(recipient) : maskEmail(recipient)}`,
    });
    return {
      ok: true,
      requestId: challenge.id,
      messageId: messageId ?? challenge.id,
      status: 'DISPATCHED',
      message: 'Verification code sent',
    };
  }

  async verify(input: {
    organizationId: string;
    recipient: string;
    code: string;
    channel?: string;
    actorType?: 'API_KEY' | 'USER';
  }) {
    const channel = (input.channel ?? 'sms').toLowerCase();
    const normalized = channel === 'sms'
      ? (normalizePhone(input.recipient ?? '') ?? input.recipient)
      : (input.recipient ?? '').trim().toLowerCase();
    const code = (input.code ?? '').trim();
    if (!/^\d{4,8}$/.test(code)) throw new BadRequestException('Invalid code format');

    const challenge = await this.prisma.otpChallenge.findFirst({
      where: {
        organizationId: input.organizationId,
        recipient: normalized,
        channel,
        status: OtpStatus.DISPATCHED,
      },
      orderBy: { createdAt: 'desc' },
    });
    if (!challenge) throw new UnauthorizedException('No active verification code for this recipient');
    if (challenge.expiresAt.getTime() < Date.now()) {
      await this.prisma.otpChallenge.updateMany({
        where: { id: challenge.id, status: OtpStatus.DISPATCHED },
        data: { status: OtpStatus.EXPIRED },
      });
      throw new UnauthorizedException('Verification code expired');
    }
    if (challenge.attempts >= challenge.maxAttempts) {
      await this.prisma.otpChallenge.updateMany({
        where: { id: challenge.id, status: OtpStatus.DISPATCHED },
        data: { status: OtpStatus.FAILED },
      });
      throw new UnauthorizedException('Verification code locked after too many attempts');
    }

    const candidate = sha256Hex(`${challenge.id}:${code}`);
    const ok = constantTimeEqual(candidate, challenge.codeHash);
    if (!ok) {
      await this.prisma.otpChallenge.update({
        where: { id: challenge.id },
        data: { attempts: { increment: 1 } },
      });
      await this.audit.record({
        organizationId: input.organizationId,
        actorType: input.actorType ?? 'API_KEY',
        action: 'otp.verify_failed',
        entityType: 'OtpChallenge',
        entityId: challenge.id,
      });
      throw new UnauthorizedException('Invalid verification code');
    }

    const updated = await this.prisma.otpChallenge.updateMany({
      where: { id: challenge.id, status: OtpStatus.DISPATCHED },
      data: { status: OtpStatus.VERIFIED, verifiedAt: new Date(), attempts: { increment: 1 } },
    });
    if (updated.count !== 1) throw new UnauthorizedException('Verification code already used');
    await this.audit.record({
      organizationId: input.organizationId,
      actorType: input.actorType ?? 'API_KEY',
      action: 'otp.verified',
      entityType: 'OtpChallenge',
      entityId: challenge.id,
    });
    return {
      ok: true,
      requestId: challenge.id,
      verified: true,
      status: 'VERIFIED',
      message: 'Code verified',
    };
  }
}
