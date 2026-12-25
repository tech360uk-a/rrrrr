import { Injectable } from '@nestjs/common';
import { PrismaService } from '../prisma/prisma.service';

export interface AuditEntry {
  organizationId?: string | null;
  userId?: string | null;
  actorType: 'USER' | 'API_KEY' | 'DEVICE' | 'SYSTEM' | 'SUPER_ADMIN';
  action: string;
  entityType?: string;
  entityId?: string;
  detail?: string;
  ip?: string | null;
}

/** Append-only audit trail. Details must be redacted by callers (no secrets,
 *  OTP codes, or full phone numbers). */
@Injectable()
export class AuditService {
  constructor(private readonly prisma: PrismaService) {}

  async record(entry: AuditEntry): Promise<void> {
    try {
      await this.prisma.auditLog.create({ data: entry });
    } catch {
      // Auditing must never break the primary operation; log line is the fallback.
      // eslint-disable-next-line no-console
      console.warn(`audit failed: ${entry.action}`);
    }
  }

  async notifyOrg(
    organizationId: string,
    title: string,
    body?: string,
  ): Promise<void> {
    await this.prisma.notification.create({
      data: { organizationId, title, body },
    });
  }
}
