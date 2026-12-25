import {
  CanActivate,
  HttpException,
  HttpStatus,
  createParamDecorator,
  ExecutionContext,
  ForbiddenException,
  Injectable,
  SetMetadata,
  UnauthorizedException,
} from '@nestjs/common';
import { Reflector } from '@nestjs/core';
import { JwtService } from '@nestjs/jwt';
import { MembershipRole, UserRole } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import { EncryptionVault, constantTimeEqual, sha256Hex } from './security';
import { RateLimitService } from './rate-limit';

export const IS_PUBLIC_KEY = 'isPublic';
export const ROLES_KEY = 'requiredRoles';
export const API_KEY_SCOPES_KEY = 'requiredApiKeyScopes';
export const DEVICE_AUTH_KEY = 'deviceAuth';

export const Public = () => SetMetadata(IS_PUBLIC_KEY, true);
export const Roles = (...roles: UserRole[]) => SetMetadata(ROLES_KEY, roles);
export const ApiKeyScopes = (...scopes: string[]) =>
  SetMetadata(API_KEY_SCOPES_KEY, scopes);
/** Route requires a paired-device token (Authorization: Bearer <deviceToken>
 *  plus X-ALO-Device-Id), used by the Android app's internal endpoints. */
export const DeviceAuth = () => SetMetadata(DEVICE_AUTH_KEY, true);

export const CurrentUser = createParamDecorator(
  (_data: unknown, ctx: ExecutionContext) => ctx.switchToHttp().getRequest().user,
);
export const CurrentOrganizationId = createParamDecorator(
  (_data: unknown, ctx: ExecutionContext) =>
    ctx.switchToHttp().getRequest().organizationId,
);
export const CurrentApiKey = createParamDecorator(
  (_data: unknown, ctx: ExecutionContext) => ctx.switchToHttp().getRequest().apiKey,
);
export const CurrentDevice = createParamDecorator(
  (_data: unknown, ctx: ExecutionContext) => ctx.switchToHttp().getRequest().device,
);

export interface AuthenticatedUser {
  id: string;
  email: string;
  role: UserRole;
}

const ROLE_RANK: Record<MembershipRole, number> = {
  MEMBER: 1,
  ADMIN: 2,
  OWNER: 3,
};

export function roleAtLeast(actual: MembershipRole, minimum: MembershipRole): boolean {
  return ROLE_RANK[actual] >= ROLE_RANK[minimum];
}

/**
 * Single global guard resolving one of three principals:
 *  1. paired device (deviceToken + X-ALO-Device-Id) on @DeviceAuth routes,
 *  2. customer API key (x-api-key or Bearer alo_live_…) with scope checks,
 *  3. user JWT, with organization context resolved from the
 *     x-organization-id header or the user's sole membership.
 * The resolved organizationId is tenant-scoping for every downstream query.
 */
@Injectable()
export class AuthGuard implements CanActivate {
  constructor(
    private readonly reflector: Reflector,
    private readonly prisma: PrismaService,
    private readonly jwt: JwtService,
    private readonly vault: EncryptionVault,
    private readonly rateLimit: RateLimitService,
  ) {}

  async canActivate(context: ExecutionContext): Promise<boolean> {
    if (this.reflector.getAllAndOverride<boolean>(IS_PUBLIC_KEY, [
      context.getHandler(),
      context.getClass(),
    ])) {
      return true;
    }
    const req = context.switchToHttp().getRequest();
    const isDeviceRoute = this.reflector.getAllAndOverride<boolean>(DEVICE_AUTH_KEY, [
      context.getHandler(),
      context.getClass(),
    ]);
    if (isDeviceRoute) {
      await this.authenticateDevice(req);
      return true;
    }

    const apiKeyCandidate = this.extractApiKey(req);
    if (apiKeyCandidate) {
      await this.authenticateApiKey(req, context, apiKeyCandidate);
      return true;
    }
    await this.authenticateUser(req);
    return true;
  }

  private bearer(req: any): string | null {
    const h = String(req.headers.authorization ?? '');
    return h.toLowerCase().startsWith('bearer ') ? h.slice(7).trim() : null;
  }

  private extractApiKey(req: any): string | null {
    const header = req.headers['x-api-key'];
    if (typeof header === 'string' && header.trim()) return header.trim();
    const bearer = this.bearer(req);
    if (bearer && bearer.startsWith('alo_')) return bearer;
    return null;
  }

  private async authenticateDevice(req: any): Promise<void> {
    const deviceId = String(req.headers['x-alo-device-id'] ?? '');
    const token = this.bearer(req);
    if (!deviceId || !token) {
      throw new UnauthorizedException('Device credentials required');
    }
    const device = await this.prisma.device.findUnique({ where: { id: deviceId } });
    if (
      !device ||
      !device.deviceTokenHash ||
      !constantTimeEqual(sha256Hex(token), device.deviceTokenHash)
    ) {
      throw new UnauthorizedException('Invalid device token');
    }
    if (device.tokenExpiresAt && device.tokenExpiresAt.getTime() < Date.now()) {
      throw new UnauthorizedException('Device token expired');
    }
    req.device = { id: device.id, organizationId: device.organizationId, status: device.status };
    req.organizationId = device.organizationId;
    req.deviceSecret = device.deviceSecretEnc
      ? this.vault.decrypt(device.deviceSecretEnc)
      : null;
    req.authType = 'DEVICE';
  }

  private async authenticateApiKey(
    req: any,
    context: ExecutionContext,
    candidate: string,
  ): Promise<void> {
    const key = await this.prisma.apiKey.findUnique({
      where: { keyHash: sha256Hex(candidate) },
      include: { organization: true },
    });
    if (!key || !key.isActive || !key.organization.isActive) {
      throw new UnauthorizedException('Invalid API key');
    }
    if (key.expiresAt && key.expiresAt.getTime() < Date.now()) {
      throw new UnauthorizedException('API key expired');
    }
    const required = this.reflector.getAllAndOverride<string[]>(API_KEY_SCOPES_KEY, [
      context.getHandler(),
      context.getClass(),
    ]);
    if (required?.length) {
      const missing = required.filter((s) => !key.scopes.includes(s));
      if (missing.length) {
        throw new ForbiddenException(`API key missing scope(s): ${missing.join(', ')}`);
      }
    }
    if (!this.rateLimit.tryAcquire(`apikey:${key.id}`, 600, 60_000)) {
      throw new HttpException('API key rate limit exceeded', HttpStatus.TOO_MANY_REQUESTS);
    }
    req.apiKey = key;
    req.organizationId = key.organizationId;
    req.authType = 'API_KEY';
    // Fire-and-forget usage bookkeeping.
    void this.prisma.apiKey
      .update({
        where: { id: key.id },
        data: { lastUsedAt: new Date(), requestCount: { increment: 1 } },
      })
      .catch(() => undefined);
  }

  private async authenticateUser(req: any): Promise<void> {
    const token = this.bearer(req);
    if (!token) throw new UnauthorizedException('Authentication required');
    let payload: { sub: string; email: string; role: UserRole };
    try {
      payload = await this.jwt.verifyAsync(token);
    } catch {
      throw new UnauthorizedException('Invalid or expired token');
    }
    const user = await this.prisma.user.findUnique({ where: { id: payload.sub } });
    if (!user || !user.isActive) throw new UnauthorizedException('User not found or inactive');
    req.user = { id: user.id, email: user.email, role: user.role } as AuthenticatedUser;
    req.authType = 'USER';

    const headerOrg = req.headers['x-organization-id'];
    const memberships = await this.prisma.membership.findMany({
      where: { userId: user.id },
      include: { organization: true },
    });
    if (typeof headerOrg === 'string' && headerOrg) {
      const m = memberships.find((x) => x.organizationId === headerOrg);
      if (!m && user.role !== UserRole.SUPER_ADMIN) {
        throw new ForbiddenException('Not a member of the requested organization');
      }
      req.organizationId = headerOrg;
      req.membershipRole = m?.role;
      return;
    }
    if (memberships.length === 1) {
      req.organizationId = memberships[0].organizationId;
      req.membershipRole = memberships[0].role;
    } else if (memberships.length === 0 && user.role !== UserRole.SUPER_ADMIN) {
      throw new ForbiddenException('User has no organization membership');
    } else if (memberships.length > 1) {
      throw new ForbiddenException(
        'Organization context required: send x-organization-id header',
      );
    }
  }
}

@Injectable()
export class RolesGuard implements CanActivate {
  constructor(private readonly reflector: Reflector) {}

  canActivate(context: ExecutionContext): boolean {
    const required = this.reflector.getAllAndOverride<UserRole[]>(ROLES_KEY, [
      context.getHandler(),
      context.getClass(),
    ]);
    if (!required?.length) return true;
    const req = context.switchToHttp().getRequest();
    if (!req.user || !required.includes(req.user.role)) {
      throw new ForbiddenException('Insufficient privileges');
    }
    return true;
  }
}
