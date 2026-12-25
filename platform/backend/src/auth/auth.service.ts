import {
  BadRequestException,
  ConflictException,
  Injectable,
  UnauthorizedException,
} from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { UserRole } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import { hashPassword, randomHex, sha256Hex, verifyPassword } from '../common/security';
import { AuditService } from '../audit/audit.service';
import { RegisterDto } from './auth.dto';

@Injectable()
export class AuthService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly jwt: JwtService,
    private readonly audit: AuditService,
  ) {}

  private slugify(name: string): string {
    const base = name.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
    return `${base || 'org'}-${randomHex(4)}`;
  }

  async issueTokens(user: { id: string; email: string; role: UserRole }) {
    const accessToken = await this.jwt.signAsync({
      sub: user.id,
      email: user.email,
      role: user.role,
    });
    const refreshToken = randomHex(32);
    await this.prisma.refreshToken.create({
      data: {
        userId: user.id,
        tokenHash: sha256Hex(refreshToken),
        expiresAt: new Date(Date.now() + 30 * 24 * 3600_000),
      },
    });
    return { accessToken, refreshToken, tokenType: 'Bearer', expiresIn: 900 };
  }

  async register(dto: RegisterDto, ip?: string) {
    const email = dto.email.toLowerCase().trim();
    const existing = await this.prisma.user.findUnique({ where: { email } });
    if (existing) throw new ConflictException('An account with this email already exists');

    const freePlan = await this.prisma.plan.findUnique({ where: { name: 'FREE' } });
    const user = await this.prisma.user.create({
      data: {
        email,
        name: dto.name,
        passwordHash: hashPassword(dto.password),
        role: UserRole.CUSTOMER,
      },
    });
    const orgName = dto.organizationName?.trim() || `${email.split('@')[0]}'s Organization`;
    const org = await this.prisma.organization.create({
      data: {
        name: orgName,
        slug: this.slugify(orgName),
        planId: freePlan?.id,
      },
    });
    await this.prisma.membership.create({
      data: { userId: user.id, organizationId: org.id, role: 'OWNER' },
    });
    await this.audit.record({
      organizationId: org.id,
      userId: user.id,
      actorType: 'USER',
      action: 'auth.register',
      entityType: 'User',
      entityId: user.id,
      ip,
    });
    const tokens = await this.issueTokens(user);
    return { user: { id: user.id, email: user.email, role: user.role }, organization: org, ...tokens };
  }

  async login(emailRaw: string, password: string, ip?: string) {
    const email = emailRaw.toLowerCase().trim();
    const user = await this.prisma.user.findUnique({ where: { email } });
    if (!user || !user.isActive || !verifyPassword(password, user.passwordHash)) {
      throw new UnauthorizedException('Invalid email or password');
    }
    await this.prisma.user.update({
      where: { id: user.id },
      data: { lastLoginAt: new Date() },
    });
    const tokens = await this.issueTokens(user);
    return {
      user: { id: user.id, email: user.email, name: user.name, role: user.role },
      ...tokens,
    };
  }

  async refresh(refreshToken: string) {
    const row = await this.prisma.refreshToken.findUnique({
      where: { tokenHash: sha256Hex(refreshToken) },
      include: { user: true },
    });
    if (!row || row.revokedAt || row.expiresAt.getTime() < Date.now() || !row.user.isActive) {
      throw new UnauthorizedException('Invalid or expired refresh token');
    }
    await this.prisma.refreshToken.update({
      where: { id: row.id },
      data: { revokedAt: new Date() },
    });
    return this.issueTokens(row.user);
  }

  async logout(refreshToken: string): Promise<void> {
    await this.prisma.refreshToken.updateMany({
      where: { tokenHash: sha256Hex(refreshToken), revokedAt: null },
      data: { revokedAt: new Date() },
    });
  }

  async me(userId: string) {
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      include: {
        memberships: {
          include: { organization: { include: { plan: true } } },
        },
      },
    });
    if (!user) throw new UnauthorizedException('User not found');
    return {
      id: user.id,
      email: user.email,
      name: user.name,
      role: user.role,
      organizations: user.memberships.map((m) => ({
        id: m.organization.id,
        name: m.organization.name,
        slug: m.organization.slug,
        role: m.role,
        plan: m.organization.plan,
      })),
    };
  }

  async requirePasswordChange(_userId: string): Promise<void> {
    // Reserved for forced-rotation flows; accounts always self-serve below.
    throw new BadRequestException('Not supported');
  }
}
