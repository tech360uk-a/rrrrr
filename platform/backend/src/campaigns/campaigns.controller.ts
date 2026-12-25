import {
  Body, Controller, Delete, Get, Param, Post, Query,
} from '@nestjs/common';
import {
  ApiKeyScopes, CurrentOrganizationId, CurrentUser,
} from '../common/auth';
import { CampaignsService } from './campaigns.service';

type UserCtx = { id: string } | undefined;

@Controller('v1')
export class CampaignsController {
  constructor(private readonly campaigns: CampaignsService) {}

  // Groups
  @Get('contact-groups')
  groups(@CurrentOrganizationId() orgId: string) {
    return this.campaigns.listGroups(orgId);
  }

  @Post('contact-groups')
  createGroup(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Body() body: { name: string; description?: string },
  ) {
    return this.campaigns.createGroup(orgId, user?.id ?? null, body);
  }

  // Contacts
  @Get('contacts')
  contacts(
    @CurrentOrganizationId() orgId: string,
    @Query('groupId') groupId?: string,
    @Query('search') search?: string,
    @Query('consentStatus') consentStatus?: string,
    @Query('take') takeRaw?: string,
    @Query('skip') skipRaw?: string,
  ) {
    return this.campaigns.listContacts(orgId, {
      groupId, search, consentStatus,
      take: Math.min(Math.max(Number(takeRaw ?? 50) || 50, 1), 500),
      skip: Math.max(Number(skipRaw ?? 0) || 0, 0),
    });
  }

  @ApiKeyScopes('contacts:write')
  @Post('contacts')
  createContact(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Body() body: { name?: string; phone: string; email?: string; groupId?: string | null; consentStatus?: string },
  ) {
    return this.campaigns.createContact(orgId, user?.id ?? null, body);
  }

  @ApiKeyScopes('contacts:write')
  @Post('contacts/import')
  importContacts(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Body() body: { groupId?: string | null; contacts: Array<{ name?: string; phone: string; email?: string }> },
  ) {
    return this.campaigns.importContacts(orgId, user?.id ?? null, body);
  }

  @Delete('contacts/:id')
  deleteContact(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
  ) {
    return this.campaigns.deleteContact(orgId, user?.id ?? null, id);
  }

  // Templates
  @Get('templates')
  templates(@CurrentOrganizationId() orgId: string) {
    return this.campaigns.listTemplates(orgId);
  }

  @Post('templates')
  createTemplate(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Body() body: { name: string; body: string; subject?: string; channel?: string },
  ) {
    return this.campaigns.createTemplate(orgId, user?.id ?? null, body);
  }

  // Suppressions
  @Get('suppressions')
  suppressions(
    @CurrentOrganizationId() orgId: string,
    @Query('activeOnly') activeOnly?: string,
  ) {
    return this.campaigns.listSuppressions(orgId, activeOnly !== 'false');
  }

  @Post('suppressions')
  addSuppression(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Body() body: { phone: string; reason?: string },
  ) {
    return this.campaigns.addSuppression(orgId, user?.id ?? null, body);
  }

  @Delete('suppressions/:id')
  removeSuppression(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
  ) {
    return this.campaigns.removeSuppression(orgId, user?.id ?? null, id);
  }

  // Campaigns
  @ApiKeyScopes('campaigns:write')
  @Get('campaigns')
  listCampaigns(@CurrentOrganizationId() orgId: string) {
    return this.campaigns.listCampaigns(orgId);
  }

  @ApiKeyScopes('campaigns:write')
  @Post('campaigns')
  createCampaign(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Body() body: {
      name: string; templateId?: string | null; groupId?: string | null;
      body?: string | null; scheduledAt?: string | null;
    },
  ) {
    return this.campaigns.createCampaign(orgId, user?.id ?? null, body);
  }

  @ApiKeyScopes('campaigns:write')
  @Get('campaigns/:id')
  getCampaign(@CurrentOrganizationId() orgId: string, @Param('id') id: string) {
    return this.campaigns.getCampaign(orgId, id);
  }

  @ApiKeyScopes('campaigns:write')
  @Post('campaigns/:id/launch')
  launch(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
  ) {
    return this.campaigns.launchCampaign(orgId, user?.id ?? null, id);
  }

  @ApiKeyScopes('campaigns:write')
  @Post('campaigns/:id/pause')
  pause(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
  ) {
    return this.campaigns.pauseCampaign(orgId, user?.id ?? null, id);
  }

  @ApiKeyScopes('campaigns:write')
  @Post('campaigns/:id/resume')
  resume(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
  ) {
    return this.campaigns.resumeCampaign(orgId, user?.id ?? null, id);
  }

  @ApiKeyScopes('campaigns:write')
  @Post('campaigns/:id/cancel')
  cancel(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
  ) {
    return this.campaigns.cancelCampaign(orgId, user?.id ?? null, id);
  }
}
