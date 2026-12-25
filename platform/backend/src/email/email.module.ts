import { Module } from '@nestjs/common';
import { EmailController, PublicEmailController } from './email.controller';
import { EmailService } from './email.service';

@Module({
  controllers: [EmailController, PublicEmailController],
  providers: [EmailService],
  exports: [EmailService],
})
export class EmailModule {}
