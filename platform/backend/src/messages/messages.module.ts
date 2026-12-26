import { Module } from '@nestjs/common';
import {
  InternalJobsController, MessagesController, PublicApiController,
} from './messages.controller';
import { SandboxController } from './sandbox.controller';
import { MessagesService } from './messages.service';
import { WebhooksModule } from '../webhooks/webhooks.module';

@Module({
  imports: [WebhooksModule],
  controllers: [MessagesController, PublicApiController, InternalJobsController, SandboxController],
  providers: [MessagesService],
  exports: [MessagesService],
})
export class MessagesModule {}
