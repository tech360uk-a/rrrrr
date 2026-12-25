import { Global, Module } from '@nestjs/common';
import { EncryptionVault } from '../common/security';
import { RateLimitService } from '../common/rate-limit';
import { AuditService } from '../audit/audit.service';
import { PrismaService } from './prisma.service';

@Global()
@Module({
  providers: [PrismaService, EncryptionVault, RateLimitService, AuditService],
  exports: [PrismaService, EncryptionVault, RateLimitService, AuditService],
})
export class PrismaModule {}
