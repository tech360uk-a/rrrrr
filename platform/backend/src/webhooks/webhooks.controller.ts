import { Body, Controller, Delete, Get, Param, Patch, Post } from '@nestjs/common';
import { CurrentOrganizationId, CurrentUser } from '../common/auth';
import { WebhooksService } from './webhooks.service';

@Controller('v1/webhooks')
export class WebhooksController {
  constructor(private readonly webhooks: WebhooksService) {}

  @Get()
  list(@CurrentOrganizationId() orgId: string) {
    return this.webhooks.list(orgId);
  }

  @Post()
  create(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Body() body: { name: string; url: string; events: string[] },
  ) {
    return this.webhooks.create(orgId, user?.id ?? null, body);
  }

  @Get(':id')
  getOne(@CurrentOrganizationId() orgId: string, @Param('id') id: string) {
    return this.webhooks.getOne(orgId, id);
  }

  @Patch(':id')
  update(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Param('id') id: string,
    @Body() body: { name?: string; url?: string; events?: string[]; isActive?: boolean },
  ) {
    return this.webhooks.update(orgId, user?.id ?? null, id, body);
  }

  @Delete(':id')
  remove(
    @CurrentOrganizationId() orgId: string,
    @CurrentUser() user: { id: string } | undefined,
    @Param('id') id: string,
  ) {
    return this.webhooks.remove(orgId, user?.id ?? null, id);
  }

  @Get(':id/deliveries')
  deliveries(@CurrentOrganizationId() orgId: string, @Param('id') id: string) {
    return this.webhooks.listDeliveries(orgId, id);
  }
}
