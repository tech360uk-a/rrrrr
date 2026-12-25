import {
  Body, Controller, Get, Param, Patch, Post, Query,
} from '@nestjs/common';
import { UserRole } from '@prisma/client';
import { CurrentUser, Roles } from '../common/auth';
import { AdminService } from './admin.service';

interface Actor { id: string }

@Controller('v1/admin')
@Roles(UserRole.SUPER_ADMIN)
export class AdminController {
  constructor(private readonly admin: AdminService) {}

  @Get('overview')
  overview() {
    return this.admin.overview();
  }

  @Get('organizations')
  organizations(@Query('take') takeRaw?: string, @Query('skip') skipRaw?: string) {
    return this.admin.listOrganizations(
      Math.min(Math.max(Number(takeRaw ?? 50) || 50, 1), 200),
      Math.max(Number(skipRaw ?? 0) || 0, 0),
    );
  }

  @Patch('organizations/:id')
  setOrganizationActive(
    @CurrentUser() actor: Actor,
    @Param('id') id: string,
    @Body() body: { isActive: boolean },
  ) {
    return this.admin.setOrganizationActive(id, !!body.isActive, actor.id);
  }

  @Get('users')
  users(@Query('take') takeRaw?: string, @Query('skip') skipRaw?: string) {
    return this.admin.listUsers(
      Math.min(Math.max(Number(takeRaw ?? 50) || 50, 1), 200),
      Math.max(Number(skipRaw ?? 0) || 0, 0),
    );
  }

  @Patch('users/:id')
  setUserActive(
    @CurrentUser() actor: Actor,
    @Param('id') id: string,
    @Body() body: { isActive: boolean },
  ) {
    return this.admin.setUserActive(id, !!body.isActive, actor.id);
  }

  @Get('plans')
  plans() {
    return this.admin.listPlans();
  }

  @Post('plans')
  upsertPlan(@CurrentUser() actor: Actor, @Body() body: any) {
    return this.admin.upsertPlan(actor.id, body);
  }

  @Get('smtp-settings')
  smtp() {
    return this.admin.getSmtpSettings();
  }

  @Patch('smtp-settings')
  updateSmtp(@CurrentUser() actor: Actor, @Body() body: any) {
    return this.admin.updateSmtpSettings(actor.id, body);
  }

  @Get('integrations')
  integrations() {
    return this.admin.getIntegrations();
  }

  @Patch('integrations')
  updateIntegrations(@CurrentUser() actor: Actor, @Body() body: any) {
    return this.admin.updateIntegrations(actor.id, body);
  }

  @Get('audit-logs')
  audit(
    @Query('organizationId') organizationId?: string,
    @Query('take') takeRaw?: string,
    @Query('skip') skipRaw?: string,
  ) {
    return this.admin.listAudit({
      organizationId,
      take: Math.min(Math.max(Number(takeRaw ?? 100) || 100, 1), 500),
      skip: Math.max(Number(skipRaw ?? 0) || 0, 0),
    });
  }

  @Get('owner-contacts')
  ownerContacts() {
    return this.admin.listOwnerContacts().then((rows) =>
      rows.map(({ phoneHash: _h, ...rest }) => rest),
    );
  }

  @Post('owner-contacts')
  addOwnerContact(@CurrentUser() actor: Actor, @Body() body: { phone: string; label?: string }) {
    return this.admin.addOwnerContact(actor.id, body);
  }

  @Post('owner-contacts/:id/verify')
  verifyOwnerContact(
    @CurrentUser() actor: Actor,
    @Param('id') id: string,
    @Body() body: { note?: string },
  ) {
    return this.admin.verifyOwnerContact(actor.id, id, body?.note);
  }
}
