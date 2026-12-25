import { Module } from '@nestjs/common';
import { OtpController, PublicOtpController } from './otp.controller';
import { OtpService } from './otp.service';
import { MessagesModule } from '../messages/messages.module';
import { EmailModule } from '../email/email.module';

@Module({
  imports: [MessagesModule, EmailModule],
  controllers: [OtpController, PublicOtpController],
  providers: [OtpService],
  exports: [OtpService],
})
export class OtpModule {}
