import { Body, Controller, Get, Post, Query } from '@nestjs/common';
import {
  ApiKeyScopes, CurrentApiKey, CurrentOrganizationId, CurrentUser,
} from '../common/auth';
import { EmailService } from './email.service';

@Controller('api/communication/v1')
export class PublicEmailController {
  constructor(private readonly email: EmailService) {}

  @ApiKeyScopes('email:send')
  @Post('email/send')
  async send(
    @CurrentOrganizationId() orgId: string,
    @CurrentApiKey() apiKey: { id: string },
    @Body() body: { to: string; subject: string; text: string; html?: string },
  ) {
    const row = await this.email.queue({
      organizationId: orgId,
      to: body.to,
      subject: body.subject,
      text: body.text,
      html: body.html ?? null,
      actorType: 'API_KEY',
    });
    void apiKey;
    return { ok: true, requestId: row.id, messageId: row.id, status: 'queued', message: 'Email queued' };
  }
}

@Controller('v1/email')
export class EmailController {
  constructor(private readonly email: EmailService) {}

  @ApiKeyScopes('email:send')
  @Post('send')
  queue(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Body() body: { to: string; subject: string; text: string; html?: string },
  ) {
    return this.email.queue({
      organizationId: orgId,
      to: body.to,
      subject: body.subject,
      text: body.text,
      html: body.html ?? null,
      actorUserId: user?.id ?? null,
      actorType: user ? 'USER' : 'API_KEY',
    });
  }

  @Get('messages')
  list(
    @CurrentOrganizationId() orgId: string,
    @Query('take') takeRaw?: string,
    @Query('skip') skipRaw?: string,
  ) {
    return this.email.list(
      orgId,
      Math.min(Math.max(Number(takeRaw ?? 50) || 50, 1), 200),
      Math.max(Number(skipRaw ?? 0) || 0, 0),
    );
  }
}
