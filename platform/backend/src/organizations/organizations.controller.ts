import { Body, Controller, Delete, Get, Param, Patch, Post } from '@nestjs/common';
import { MembershipRole, UserRole } from '@prisma/client';
import { CurrentUser, CurrentOrganizationId } from '../common/auth';
import { OrganizationsService } from './organizations.service';

interface UserCtx { id: string; role: UserRole }

@Controller('v1/organizations')
export class OrganizationsController {
  constructor(private readonly orgs: OrganizationsService) {}

  @Get()
  list(@CurrentUser() user: UserCtx) {
    return this.orgs.listForUser(user.id, user.role === UserRole.SUPER_ADMIN);
  }

  @Post()
  create(@CurrentUser() user: UserCtx, @Body() body: { name: string }) {
    return this.orgs.create(user.id, body.name ?? '');
  }

  @Get(':id')
  getOne(
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
    @CurrentOrganizationId() _ctxOrgId: string,
  ) {
    return this.orgs.getOne(user.id, id, user.role === UserRole.SUPER_ADMIN);
  }

  @Patch(':id')
  rename(@CurrentUser() user: UserCtx, @Param('id') id: string, @Body() body: { name: string }) {
    return this.orgs.rename(user.id, id, body.name ?? '', user.role === UserRole.SUPER_ADMIN);
  }

  @Get(':id/members')
  members(@CurrentUser() user: UserCtx, @Param('id') id: string) {
    return this.orgs.listMembers(user.id, id, user.role === UserRole.SUPER_ADMIN);
  }

  @Post(':id/members')
  addMember(
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
    @Body() body: { email: string; role?: MembershipRole },
  ) {
    return this.orgs.addMember(
      user.id, id, body.email ?? '', body.role ?? 'MEMBER',
      user.role === UserRole.SUPER_ADMIN,
    );
  }

  @Delete(':id/members/:userId')
  removeMember(
    @CurrentUser() user: UserCtx,
    @Param('id') id: string,
    @Param('userId') userId: string,
  ) {
    return this.orgs.removeMember(user.id, id, userId, user.role === UserRole.SUPER_ADMIN);
  }
}
