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
  @Get('api/v1/releases/latest')
  latestRelease() {
    const versionCode = Number.parseInt(process.env.APP_LATEST_VERSION_CODE ?? '', 10);
    const versionName = (process.env.APP_LATEST_VERSION_NAME ?? '').trim();
    const apkUrl = (process.env.APP_LATEST_APK_URL ?? '').trim();
    const sha256 = (process.env.APP_LATEST_APK_SHA256 ?? '').trim().toLowerCase();
    const releaseNotes = (process.env.APP_LATEST_RELEASE_NOTES ?? '').trim();
    const mandatory = (process.env.APP_LATEST_MANDATORY ?? 'false').toLowerCase() === 'true';

    let validHttps = false;
    try {
      const parsed = new URL(apkUrl);
      validHttps =
        parsed.protocol === 'https:' &&
        !parsed.username &&
        !parsed.password &&
        Boolean(parsed.hostname);
    } catch {
      validHttps = false;
    }

    if (
      !Number.isInteger(versionCode) ||
      versionCode <= 0 ||
      !versionName ||
      !validHttps ||
      !/^[0-9a-f]{64}$/.test(sha256)
    ) {
      return {
        available: false,
        reason: 'No verified signed release configured on server.',
      };
    }

    return {
      available: true,
      versionCode,
      versionName,
      apkUrl,
      sha256,
      releaseNotes,
      mandatory,
      publishedAt: new Date().toISOString(),
    };
  }

  @Public()
  @Get()
  root() {
    return {
      service: 'ALO Gateway Platform API',
      version: '1.0.0',
      health: '/health',
      releases: '/api/v1/releases/latest',
      docs: 'See docs in repository: platform/docs/API.md',
    };
  }
}
