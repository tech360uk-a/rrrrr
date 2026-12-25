import {
  BadRequestException,
  ForbiddenException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { PrismaService } from '../prisma/prisma.service';
import { generateApiKey, sha256Hex } from '../common/security';
import { AuditService } from '../audit/audit.service';

export const API_KEY_SCOPES = [
  'sms:send',
  'sms:read',
  'otp:send',
  'otp:verify',
  'email:send',
  'usage:read',
  'devices:read',
  'inbox:read',
  'campaigns:write',
  'contacts:write',
  'webhooks:write',
] as const;

@Injectable()
export class ApiKeysService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly audit: AuditService,
  ) {}

  private validateScopes(scopes: string[]): string[] {
    const clean = [...new Set((scopes ?? []).map((s) => s.trim()).filter(Boolean))];
    if (!clean.length) throw new BadRequestException('At least one scope is required');
    const invalid = clean.filter((s) => !(API_KEY_SCOPES as readonly string[]).includes(s));
    if (invalid.length) {
      throw new BadRequestException(`Unknown scope(s): ${invalid.join(', ')}`);
    }
    return clean;
  }

  async create(
    organizationId: string,
    actorUserId: string | null,
    input: { name: string; scopes: string[]; expiresAt?: string | null },
  ) {
    const name = (input.name ?? '').trim();
    if (!name) throw new BadRequestException('API key name is required');
    const scopes = this.validateScopes(input.scopes);
    const org = await this.prisma.organization.findUnique({
      where: { id: organizationId },
      include: { plan: true },
    });
    if (!org) throw new NotFoundException('Organization not found');
    const maxKeys = org.plan?.maxApiKeys ?? 5;
    const active = await this.prisma.apiKey.count({
      where: { organizationId, isActive: true },
    });
    if (active >= maxKeys) {
      throw new ForbiddenException(`Plan allows at most ${maxKeys} active API keys`);
    }
    const { secret, prefix } = generateApiKey();
    const row = await this.prisma.apiKey.create({
      data: {
        organizationId,
        name,
        keyPrefix: prefix,
        keyHash: sha256Hex(secret),
        scopes,
        expiresAt: input.expiresAt ? new Date(input.expiresAt) : null,
        createdById: actorUserId,
      },
    });
    await this.audit.record({
      organizationId,
      userId: actorUserId,
      actorType: actorUserId ? 'USER' : 'API_KEY',
      action: 'api_key.create',
      entityType: 'ApiKey',
      entityId: row.id,
      detail: `name=${name} scopes=${scopes.join(',')}`,
    });
    // The plaintext secret is returned exactly once, here.
    return { ...row, secret };
  }

  list(organizationId: string) {
    return this.prisma.apiKey.findMany({
      where: { organizationId },
      orderBy: { createdAt: 'desc' },
      select: {
        id: true, name: true, keyPrefix: true, scopes: true, isActive: true,
        expiresAt: true, lastUsedAt: true, requestCount: true, createdAt: true, updatedAt: true,
      },
    });
  }

  private async owned(organizationId: string, id: string) {
    const row = await this.prisma.apiKey.findFirst({ where: { id, organizationId } });
    if (!row) throw new NotFoundException('API key not found');
    return row;
  }

  async revoke(organizationId: string, actorUserId: string | null, id: string) {
    const row = await this.owned(organizationId, id);
    const updated = await this.prisma.apiKey.update({
      where: { id: row.id },
      data: { isActive: false },
    });
    await this.audit.record({
      organizationId,
      userId: actorUserId,
      actorType: actorUserId ? 'USER' : 'API_KEY',
      action: 'api_key.revoke',
      entityType: 'ApiKey',
      entityId: id,
    });
    return updated;
  }

  async rotate(organizationId: string, actorUserId: string | null, id: string) {
    const row = await this.owned(organizationId, id);
    await this.prisma.apiKey.update({ where: { id: row.id }, data: { isActive: false } });
    const created = await this.create(organizationId, actorUserId, {
      name: row.name,
      scopes: row.scopes,
      expiresAt: row.expiresAt?.toISOString() ?? null,
    });
    await this.audit.record({
      organizationId,
      userId: actorUserId,
      actorType: 'USER',
      action: 'api_key.rotate',
      entityType: 'ApiKey',
      entityId: created.id,
      detail: `rotatedFrom=${row.id}`,
    });
    return created;
  }
}
