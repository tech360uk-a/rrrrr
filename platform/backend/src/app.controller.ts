import { Controller, Get } from '@nestjs/common';
import { PrismaService } from './prisma/prisma.service';
import { QueuesService } from './queues/queues.service';
import { Public } from './common/auth';

@Controller()
export class AppController {
  constructor(
    private readonly prisma: PrismaService,
    private readonly queues: QueuesService,
  ) {}

  @Public()
  @Get('health')
  async health() {
    let database = 'DOWN';
    try {
      await this.prisma.$queryRaw`SELECT 1`;
      database = 'UP';
    } catch {
      database = 'DOWN';
    }
    const redis = (await this.queues.ping()) ? 'UP' : 'DOWN';
    return {
      ok: database === 'UP' && redis === 'UP',
      status: database === 'UP' && redis === 'UP' ? 'UP' : 'DEGRADED',
      db: database === 'UP' ? 'ok' : 'down',
      redis: redis === 'UP' ? 'ok' : 'down',
      version: '1.0.0',
      services: { database, redis },
      timestamp: new Date().toISOString(),
    };
  }

  @Public()
  @Get()
  root() {
    return {
      service: 'ALO Gateway Platform API',
      version: '1.0.0',
      health: '/health',
      docs: 'See docs in repository: platform/docs/API.md',
    };
  }
}
