import { Body, Controller, Delete, ForbiddenException, Get, Param, Post } from '@nestjs/common';
import { CurrentOrganizationId, CurrentUser } from '../common/auth';
import { ApiKeysService } from './api-keys.service';

@Controller('v1/api-keys')
export class ApiKeysController {
  constructor(private readonly keys: ApiKeysService) {}

  private requireUser(user: unknown): { id: string } {
    if (!user || typeof user !== 'object') {
      throw new ForbiddenException('API keys are managed from a user session, not an API key');
    }
    return user as { id: string };
  }

  @Get()
  list(@CurrentUser() user: unknown, @CurrentOrganizationId() orgId: string) {
    this.requireUser(user);
    return this.keys.list(orgId);
  }

  @Post()
  create(
    @CurrentUser() user: unknown,
    @CurrentOrganizationId() orgId: string,
    @Body() body: { name: string; scopes: string[]; expiresAt?: string | null },
  ) {
    const u = this.requireUser(user);
    return this.keys.create(orgId, u.id, body);
  }

  @Post(':id/rotate')
  rotate(
    @CurrentUser() user: unknown,
    @CurrentOrganizationId() orgId: string,
    @Param('id') id: string,
  ) {
    const u = this.requireUser(user);
    return this.keys.rotate(orgId, u.id, id);
  }

  @Delete(':id')
  revoke(
    @CurrentUser() user: unknown,
    @CurrentOrganizationId() orgId: string,
    @Param('id') id: string,
  ) {
    const u = this.requireUser(user);
    return this.keys.revoke(orgId, u.id, id);
  }
}
