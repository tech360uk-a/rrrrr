import {
  Body, Controller, Delete, Get, Param, Post, Query, Req, UnauthorizedException,
} from '@nestjs/common';
import { DeviceStatus } from '@prisma/client';
import {
  CurrentDevice, CurrentOrganizationId, CurrentUser, DeviceAuth, Public,
} from '../common/auth';
import { constantTimeEqual, hmacSha256Hex } from '../common/security';
import { DevicesService, SimTelemetryInput } from './devices.service';

interface SimpleReq {
  headers: Record<string, string | string[] | undefined>;
  deviceSecret?: string | null;
}

function header(req: SimpleReq, name: string): string {
  const v = req.headers[name.toLowerCase()];
  return Array.isArray(v) ? (v[0] ?? '') : (v ?? '');
}

function verifySignature(req: SimpleReq, expectedPayload: string, deviceId: string) {
  const secret = req.deviceSecret;
  const ts = header(req, 'x-alo-timestamp');
  const sig = header(req, 'x-alo-signature');
  if (!secret || !sig || !ts) throw new UnauthorizedException('Device signature required');
  const now = Number(ts);
  if (!Number.isFinite(now) || Math.abs(Date.now() - now) > 300_000) {
    throw new UnauthorizedException('Device signature timestamp outside tolerance');
  }
  const expected = hmacSha256Hex(secret, expectedPayload);
  if (!constantTimeEqual(expected, sig.toLowerCase())) {
    throw new UnauthorizedException('Invalid device signature');
  }
  void deviceId;
}

/** Android internal endpoints: base path api/internal/communication. */
@Controller('api/internal/communication')
export class InternalDevicesController {
  constructor(private readonly devices: DevicesService) {}

  @Public()
  @Post('devices/enroll')
  enroll(@Body() body: any) {
    return this.devices.enroll({
      enrollmentToken: String(body?.enrollmentToken ?? ''),
      deviceId: String(body?.deviceId ?? ''),
      deviceName: String(body?.deviceName ?? ''),
      model: body?.model ?? undefined,
      manufacturer: body?.manufacturer ?? undefined,
      androidVersion: body?.androidVersion ?? undefined,
      appVersion: body?.appVersion ?? undefined,
      sims: (body?.sims ?? []) as SimTelemetryInput[],
    });
  }

  @DeviceAuth()
  @Post('devices/heartbeat')
  heartbeat(
    @Body() body: any,
    @CurrentDevice() device: { id: string; organizationId: string },
    @Req() req: SimpleReq,
  ) {
    const deviceId = String(body?.deviceId ?? device.id);
    const ts = header(req, 'x-alo-timestamp');
    verifySignature(req, `${deviceId}:${ts}:heartbeat`, deviceId);
    return this.devices.heartbeat(deviceId, device.organizationId, {
      batteryPercent: body?.batteryPercent,
      isCharging: body?.isCharging,
      networkType: body?.networkType,
      signalDbm: body?.signalDbm ?? null,
      queueDepth: body?.queueDepth,
      sims: (body?.sims ?? []) as SimTelemetryInput[],
    });
  }

  @DeviceAuth()
  @Post('devices/token/rotate')
  rotate(
    @Body() body: any,
    @CurrentDevice() device: { id: string; organizationId: string },
  ) {
    return this.devices.rotateToken(
      String(body?.deviceId ?? device.id),
      device.organizationId,
      body?.reason,
    );
  }

  @DeviceAuth()
  @Post('devices/revoke')
  revoke(
    @Body() body: any,
    @CurrentDevice() device: { id: string; organizationId: string },
  ) {
    return this.devices.revoke(
      String(body?.deviceId ?? device.id),
      device.organizationId,
      'device-self',
      body?.reason,
    );
  }
}

/** Dashboard device management + QR pairing sessions. */
@Controller('v1/devices')
export class DevicesController {
  constructor(private readonly devices: DevicesService) {}

  @Get()
  list(@CurrentOrganizationId() orgId: string) {
    return this.devices.listDevices(orgId);
  }

  @Get(':id')
  getOne(@CurrentOrganizationId() orgId: string, @Param('id') id: string) {
    return this.devices.getDevice(orgId, id);
  }

  @Post('pairing-sessions')
  createPairing(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string },
    @Body() body: { label?: string; publicBaseUrl?: string },
  ) {
    return this.devices.createPairingSession(orgId, user.id, body?.label);
  }

  @Get('pairing-sessions')
  listPairing(@CurrentOrganizationId() orgId: string) {
    return this.devices.listPairingSessions(orgId);
  }

  @Post('enrollment-tokens')
  createEnrollment(
    @CurrentOrganizationId() orgId: string,
    @Body() body: { label?: string; expiresAt?: string },
  ) {
    return this.devices.createEnrollmentToken(orgId, body?.label, body?.expiresAt);
  }

  @Post(':id/suspend')
  suspend(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string },
    @Param('id') id: string,
  ) {
    return this.devices.setStatus(orgId, id, DeviceStatus.SUSPENDED, user.id);
  }

  @Post(':id/activate')
  activate(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string },
    @Param('id') id: string,
  ) {
    return this.devices.setStatus(orgId, id, DeviceStatus.ACTIVE, user.id);
  }

  @Delete(':id')
  revoke(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string },
    @Param('id') id: string,
  ) {
    return this.devices.setStatus(orgId, id, DeviceStatus.REVOKED, user.id);
  }
}

export { verifySignature };
