import {
  BadRequestException,
  ForbiddenException,
  Injectable,
  NotFoundException,
  UnauthorizedException,
} from '@nestjs/common';
import { DeviceStatus, Prisma } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import { EncryptionVault, randomHex, sha256Hex } from '../common/security';
import { AuditService } from '../audit/audit.service';

export interface SimTelemetryInput {
  subscriptionId: number;
  slotIndex: number;
  carrierName?: string;
  countryIso?: string;
  mccMnc?: string;
  isRoaming?: boolean;
  isEnabled?: boolean;
  signalLevel?: number;
  signalDbm?: number | null;
}

export const DEVICE_TOKEN_TTL_MS = 90 * 24 * 3600_000;
export const PAIRING_TTL_MS = 10 * 60_000;

@Injectable()
export class DevicesService {
  constructor(
    private readonly prisma: PrismaService,
    private readonly vault: EncryptionVault,
    private readonly audit: AuditService,
  ) {}

  devicePolicy() {
    return {
      pollingIntervalSeconds: 15,
      heartbeatIntervalSeconds: 60,
      maxMessagesPerMinute: 60,
      maxMessagesPerHour: 1000,
    };
  }

  /** Resolve an enrollment/pairing token to its organization and consume it.
   *  Accepts either an org EnrollmentToken or a QR PairingSession token. */
  private async consumeEnrollmentToken(token: string): Promise<string> {
    if (!token || token.length < 8) {
      throw new UnauthorizedException('Invalid enrollment token');
    }
    const hash = sha256Hex(token);
    const now = new Date();
    const pairing = await this.prisma.pairingSession.findUnique({ where: { tokenHash: hash } });
    if (pairing) {
      if (pairing.consumedAt || pairing.expiresAt.getTime() < now.getTime()) {
        throw new UnauthorizedException('Pairing token expired or already used');
      }
      await this.prisma.pairingSession.update({
        where: { id: pairing.id },
        data: { consumedAt: now },
      });
      return pairing.organizationId;
    }
    const enrollment = await this.prisma.enrollmentToken.findUnique({ where: { tokenHash: hash } });
    if (
      enrollment &&
      enrollment.isActive &&
      !enrollment.consumedAt &&
      (!enrollment.expiresAt || enrollment.expiresAt.getTime() >= now.getTime())
    ) {
      await this.prisma.enrollmentToken.update({
        where: { id: enrollment.id },
        data: { consumedAt: now, isActive: false },
      });
      return enrollment.organizationId;
    }
    throw new UnauthorizedException('Invalid enrollment token');
  }

  private async upsertSims(deviceId: string, sims: SimTelemetryInput[] | undefined) {
    for (const s of sims ?? []) {
      await this.prisma.simInfo.upsert({
        where: { deviceId_subscriptionId: { deviceId, subscriptionId: s.subscriptionId } },
        create: {
          deviceId,
          subscriptionId: s.subscriptionId,
          slotIndex: s.slotIndex ?? 0,
          carrierName: s.carrierName ?? null,
          countryIso: s.countryIso ?? null,
          mccMnc: s.mccMnc ?? null,
          isRoaming: s.isRoaming ?? false,
          isEnabled: s.isEnabled ?? true,
          signalLevel: s.signalLevel ?? null,
          signalDbm: s.signalDbm ?? null,
        },
        update: {
          slotIndex: s.slotIndex ?? 0,
          carrierName: s.carrierName ?? null,
          countryIso: s.countryIso ?? null,
          mccMnc: s.mccMnc ?? null,
          isRoaming: s.isRoaming ?? false,
          isEnabled: s.isEnabled ?? true,
          signalLevel: s.signalLevel ?? null,
          signalDbm: s.signalDbm ?? null,
        },
      });
    }
  }

  async enroll(input: {
    enrollmentToken: string;
    deviceId: string;
    deviceName: string;
    model?: string;
    manufacturer?: string;
    androidVersion?: string;
    appVersion?: string;
    sims?: SimTelemetryInput[];
  }) {
    const deviceId = (input.deviceId ?? '').trim();
    if (!deviceId) throw new BadRequestException('deviceId is required');
    const organizationId = await this.consumeEnrollmentToken(input.enrollmentToken);
    const org = await this.prisma.organization.findUnique({
      where: { id: organizationId },
      include: { plan: true },
    });
    if (!org || !org.isActive) throw new ForbiddenException('Organization unavailable');

    const existing = await this.prisma.device.findUnique({ where: { id: deviceId } });
    if (existing && existing.organizationId !== organizationId) {
      throw new ForbiddenException('Device is already bound to another organization');
    }
    if (!existing) {
      const maxDevices = org.plan?.maxDevices ?? 5;
      const count = await this.prisma.device.count({
        where: { organizationId, status: { not: DeviceStatus.REVOKED } },
      });
      if (count >= maxDevices) {
        throw new ForbiddenException(`Plan allows at most ${maxDevices} devices`);
      }
    }

    const deviceToken = randomHex(32);
    const deviceSecret = randomHex(32);
    const tokenExpiresAt = new Date(Date.now() + DEVICE_TOKEN_TTL_MS);
    const device = await this.prisma.device.upsert({
      where: { id: deviceId },
      create: {
        id: deviceId,
        organizationId,
        name: input.deviceName || deviceId,
        model: input.model ?? null,
        manufacturer: input.manufacturer ?? null,
        androidVersion: input.androidVersion ?? null,
        appVersion: input.appVersion ?? null,
        status: DeviceStatus.ACTIVE,
        deviceTokenHash: sha256Hex(deviceToken),
        deviceSecretEnc: this.vault.encrypt(deviceSecret),
        tokenExpiresAt,
        lastHeartbeatAt: new Date(),
      },
      update: {
        name: input.deviceName || deviceId,
        model: input.model ?? null,
        manufacturer: input.manufacturer ?? null,
        androidVersion: input.androidVersion ?? null,
        appVersion: input.appVersion ?? null,
        status: DeviceStatus.ACTIVE,
        deviceTokenHash: sha256Hex(deviceToken),
        deviceSecretEnc: this.vault.encrypt(deviceSecret),
        tokenExpiresAt,
        lastHeartbeatAt: new Date(),
      },
    });
    await this.upsertSims(device.id, input.sims);
    await this.audit.record({
      organizationId,
      actorType: 'DEVICE',
      action: 'device.enroll',
      entityType: 'Device',
      entityId: device.id,
      detail: `model=${input.model ?? ''}`,
    });
    return {
      ok: true,
      deviceId: device.id,
      organizationId,
      deviceToken,
      deviceSecret,
      tokenExpiresAt: tokenExpiresAt.getTime(),
      status: device.status,
      policy: this.devicePolicy(),
      message: 'Device enrolled',
    };
  }

  async heartbeat(
    deviceId: string,
    organizationId: string,
    input: {
      batteryPercent?: number;
      isCharging?: boolean;
      networkType?: string;
      signalDbm?: number | null;
      queueDepth?: number;
      sims?: SimTelemetryInput[];
    },
  ) {
    const device = await this.prisma.device.findFirst({
      where: { id: deviceId, organizationId },
    });
    if (!device) throw new NotFoundException('Device not found');
    await this.prisma.device.update({
      where: { id: device.id },
      data: {
        batteryPercent: input.batteryPercent ?? null,
        isCharging: input.isCharging ?? null,
        networkType: input.networkType ?? null,
        signalDbm: input.signalDbm ?? null,
        queueDepth: input.queueDepth ?? null,
        lastHeartbeatAt: new Date(),
      },
    });
    if (input.sims?.length) await this.upsertSims(device.id, input.sims);
    const pendingJobsCount = await this.prisma.message.count({
      where: { organizationId, status: 'QUEUED' },
    });
    return {
      ok: true,
      status: device.status === DeviceStatus.REVOKED ? 'REVOKED' : device.status,
      pendingJobsCount,
      policy: this.devicePolicy(),
      serverTime: Date.now(),
      message: 'Heartbeat received',
    };
  }

  async rotateToken(deviceId: string, organizationId: string, reason?: string) {
    const device = await this.prisma.device.findFirst({ where: { id: deviceId, organizationId } });
    if (!device || device.status === DeviceStatus.REVOKED) {
      throw new NotFoundException('Device not found or revoked');
    }
    const deviceToken = randomHex(32);
    const deviceSecret = randomHex(32);
    const tokenExpiresAt = new Date(Date.now() + DEVICE_TOKEN_TTL_MS);
    await this.prisma.device.update({
      where: { id: device.id },
      data: {
        deviceTokenHash: sha256Hex(deviceToken),
        deviceSecretEnc: this.vault.encrypt(deviceSecret),
        tokenExpiresAt,
      },
    });
    await this.audit.record({
      organizationId,
      actorType: 'DEVICE',
      action: 'device.token.rotate',
      entityType: 'Device',
      entityId: device.id,
      detail: reason ? `reason=${reason}` : undefined,
    });
    return {
      ok: true,
      deviceToken,
      deviceSecret,
      tokenExpiresAt: tokenExpiresAt.getTime(),
      message: 'Token rotated',
    };
  }

  async revoke(deviceId: string, organizationId: string, actor: string, reason?: string) {
    const device = await this.prisma.device.findFirst({ where: { id: deviceId, organizationId } });
    if (!device) throw new NotFoundException('Device not found');
    await this.prisma.device.update({
      where: { id: device.id },
      data: { status: DeviceStatus.REVOKED, deviceTokenHash: null, deviceSecretEnc: null, tokenExpiresAt: null },
    });
    await this.audit.record({
      organizationId,
      actorType: 'DEVICE',
      action: 'device.revoke',
      entityType: 'Device',
      entityId: device.id,
      detail: reason ? `reason=${reason} by=${actor}` : `by=${actor}`,
    });
    return { ok: true, status: 'REVOKED', message: 'Device revoked' };
  }

  // ---- Dashboard-facing helpers ----

  listDevices(organizationId: string) {
    return this.prisma.device.findMany({
      where: { organizationId },
      include: { sims: true, _count: { select: { messages: true, inboundMessages: true } } },
      orderBy: { createdAt: 'desc' },
    });
  }

  async getDevice(organizationId: string, id: string) {
    const device = await this.prisma.device.findFirst({
      where: { id, organizationId },
      include: { sims: true },
    });
    if (!device) throw new NotFoundException('Device not found');
    const { deviceSecretEnc: _s, deviceTokenHash: _t, ...safe } = device;
    return safe;
  }

  async setStatus(organizationId: string, id: string, status: DeviceStatus, actorId: string) {
    const device = await this.prisma.device.findFirst({ where: { id, organizationId } });
    if (!device) throw new NotFoundException('Device not found');
    const data: Prisma.DeviceUpdateInput =
      status === DeviceStatus.REVOKED
        ? { status, deviceTokenHash: null, deviceSecretEnc: null, tokenExpiresAt: null }
        : { status };
    const updated = await this.prisma.device.update({ where: { id }, data });
    await this.audit.record({
      organizationId, userId: actorId, actorType: 'USER',
      action: `device.${status.toLowerCase()}`, entityType: 'Device', entityId: id,
    });
    const { deviceSecretEnc: _s, deviceTokenHash: _t, ...safe } = updated;
    return safe;
  }

  /** Create a short-lived, single-use QR pairing session. The plaintext token
   *  is returned once and encoded only in the QR payload for the phone. */
  async createPairingSession(organizationId: string, actorUserId: string | null, label?: string) {
    const token = randomHex(24);
    const expiresAt = new Date(Date.now() + PAIRING_TTL_MS);
    const row = await this.prisma.pairingSession.create({
      data: {
        organizationId,
        tokenHash: sha256Hex(token),
        expiresAt,
        createdById: actorUserId,
      },
    });
    await this.audit.record({
      organizationId, userId: actorUserId, actorType: 'USER',
      action: 'device.pairing_session.create', entityType: 'PairingSession', entityId: row.id,
      detail: label ? `label=${label}` : undefined,
    });
    return {
      id: row.id,
      pairingToken: token,
      expiresAt: expiresAt.toISOString(),
      expiresInSeconds: Math.round(PAIRING_TTL_MS / 1000),
    };
  }

  async createEnrollmentToken(
    organizationId: string,
    label: string | undefined,
    expiresAtIso: string | undefined,
  ) {
    const token = randomHex(32);
    const row = await this.prisma.enrollmentToken.create({
      data: {
        organizationId,
        tokenHash: sha256Hex(token),
        label: label ?? null,
        expiresAt: expiresAtIso ? new Date(expiresAtIso) : null,
      },
    });
    await this.audit.record({
      organizationId, actorType: 'USER',
      action: 'device.enrollment_token.create', entityType: 'EnrollmentToken', entityId: row.id,
    });
    return { id: row.id, enrollmentToken: token, expiresAt: row.expiresAt };
  }

  async listPairingSessions(organizationId: string) {
    return this.prisma.pairingSession.findMany({
      where: { organizationId },
      orderBy: { createdAt: 'desc' },
      take: 50,
      select: {
        id: true, expiresAt: true, consumedAt: true, deviceId: true, createdAt: true,
      },
    });
  }
}
