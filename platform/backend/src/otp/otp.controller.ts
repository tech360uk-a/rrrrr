import { Body, Controller, Post } from '@nestjs/common';
import {
  ApiKeyScopes, CurrentOrganizationId, CurrentUser,
} from '../common/auth';
import { OtpService } from './otp.service';

@Controller('api/communication/v1')
export class PublicOtpController {
  constructor(private readonly otp: OtpService) {}

  @ApiKeyScopes('otp:send')
  @Post('otp/send')
  send(
    @CurrentOrganizationId() orgId: string,
    @Body() body: { to?: string; recipient?: string; channel?: string; length?: number; purpose?: string },
  ) {
    return this.otp.send({
      organizationId: orgId,
      recipient: body.to ?? body.recipient ?? '',
      channel: body.channel,
      length: body.length,
      actorType: 'API_KEY',
    });
  }

  @ApiKeyScopes('otp:verify')
  @Post('otp/verify')
  verify(
    @CurrentOrganizationId() orgId: string,
    @Body() body: { to?: string; recipient?: string; code: string; channel?: string; purpose?: string },
  ) {
    return this.otp.verify({
      organizationId: orgId,
      recipient: body.to ?? body.recipient ?? '',
      code: body.code,
      channel: body.channel,
      actorType: 'API_KEY',
    });
  }
}

@Controller('v1/otp')
export class OtpController {
  constructor(private readonly otp: OtpService) {}

  @ApiKeyScopes('otp:send')
  @Post('send')
  send(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Body() body: { recipient: string; channel?: string; length?: number },
  ) {
    return this.otp.send({
      organizationId: orgId,
      recipient: body.recipient,
      channel: body.channel,
      length: body.length,
      actorType: user ? 'USER' : 'API_KEY',
      actorUserId: user?.id ?? null,
    });
  }

  @ApiKeyScopes('otp:verify')
  @Post('verify')
  verify(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Body() body: { recipient: string; code: string; channel?: string },
  ) {
    return this.otp.verify({
      organizationId: orgId,
      recipient: body.recipient,
      code: body.code,
      channel: body.channel,
      actorType: user ? 'USER' : 'API_KEY',
    });
  }
}
