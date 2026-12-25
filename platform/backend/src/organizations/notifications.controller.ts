import { Body, Controller, Get, Param, Patch } from '@nestjs/common';
import { CurrentOrganizationId, CurrentUser } from '../common/auth';
import { PrismaService } from '../prisma/prisma.service';

@Controller('v1/notifications')
export class NotificationsController {
  constructor(private readonly prisma: PrismaService) {}

  @Get()
  list(@CurrentUser() user: { id: string }, @CurrentOrganizationId() orgId: string) {
    return this.prisma.notification.findMany({
      where: { OR: [{ organizationId: orgId }, { userId: user.id }] },
      orderBy: { createdAt: 'desc' },
      take: 100,
    });
  }

  @Patch(':id/read')
  async markRead(
    @CurrentUser() user: { id: string },
    @CurrentOrganizationId() orgId: string,
    @Param('id') id: string,
    @Body() _body: unknown,
  ) {
    await this.prisma.notification.updateMany({
      where: { id, OR: [{ organizationId: orgId }, { userId: user.id }] },
      data: { isRead: true },
    });
    return { ok: true };
  }
}
