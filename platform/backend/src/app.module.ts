import { Module } from '@nestjs/common';
import { ConfigModule } from '@nestjs/config';
import { JwtModule } from '@nestjs/jwt';
import { APP_GUARD } from '@nestjs/core';
import { PrismaModule } from './prisma/prisma.module';
import { QueuesModule } from './queues/queues.module';
import { AuthGuard, RolesGuard } from './common/auth';
import { AuthModule } from './auth/auth.module';
import { OrganizationsModule } from './organizations/organizations.module';
import { ApiKeysModule } from './api-keys/api-keys.module';
import { DevicesModule } from './devices/devices.module';
import { MessagesModule } from './messages/messages.module';
import { CampaignsModule } from './campaigns/campaigns.module';
import { WebhooksModule } from './webhooks/webhooks.module';
import { OtpModule } from './otp/otp.module';
import { EmailModule } from './email/email.module';
import { AdminModule } from './admin/admin.module';
import { AppController } from './app.controller';

@Module({
  imports: [
    ConfigModule.forRoot({ isGlobal: true }),
    JwtModule.registerAsync({
      global: true,
      useFactory: () => ({
        secret:
          process.env.JWT_SECRET ??
          (() => {
            throw new Error('JWT_SECRET environment variable is required');
          })(),
        signOptions: { expiresIn: '15m' },
      }),
    }),
    PrismaModule,
    QueuesModule,
    AuthModule,
    OrganizationsModule,
    ApiKeysModule,
    DevicesModule,
    MessagesModule,
    CampaignsModule,
    WebhooksModule,
    OtpModule,
    EmailModule,
    AdminModule,
  ],
  controllers: [AppController],
  providers: [
    { provide: APP_GUARD, useClass: AuthGuard },
    { provide: APP_GUARD, useClass: RolesGuard },
  ],
})
export class AppModule {}
