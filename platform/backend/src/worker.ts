import 'reflect-metadata';
import { Logger } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import { Worker } from 'bullmq';
import IORedis from 'ioredis';
import { AppModule } from './app.module';
import {
  QUEUE_EMAIL_SEND,
  QUEUE_SMS_ASSIGN,
  QUEUE_WEBHOOK_DELIVERY,
} from './queues/queues.service';
import { QueuesService } from './queues/queues.service';
import { MessagesService } from './messages/messages.service';
import { WebhooksService } from './webhooks/webhooks.service';
import { EmailService } from './email/email.service';
import { CampaignsService } from './campaigns/campaigns.service';

async function bootstrap(): Promise<void> {
  const logger = new Logger('Worker');
  const ctx = await NestFactory.createApplicationContext(AppModule, { logger });
  const messages = ctx.get(MessagesService);
  const webhooks = ctx.get(WebhooksService);
  const email = ctx.get(EmailService);
  const campaigns = ctx.get(CampaignsService);

  const connection = new IORedis(process.env.REDIS_URL ?? 'redis://localhost:6379', {
    maxRetriesPerRequest: null,
  });

  const assignAttempts = new Map<string, number>();
  const assignWorker = new Worker(
    QUEUE_SMS_ASSIGN,
    async (job) => {
      const { messageId } = job.data as { messageId: string };
      const assigned = await messages.assignOne(messageId);
      if (!assigned) {
        const attempts = (assignAttempts.get(messageId) ?? 0) + 1;
        assignAttempts.set(messageId, attempts);
        if (attempts <= 20) {
          // No online device yet: retry in 30s via delayed re-enqueue.
          await ctx.get(QueuesService).enqueueAssignDelayed(messageId, 30_000);
        } else {
          assignAttempts.delete(messageId);
          logger.warn(`Message ${messageId} still unassigned after ${attempts} retries; left QUEUED`);
        }
      } else {
        assignAttempts.delete(messageId);
      }
    },
    { connection },
  );

  const webhookWorker = new Worker(
    QUEUE_WEBHOOK_DELIVERY,
    async (job) => {
      const { webhookId, eventType, payload, attempt } = job.data as {
        webhookId: string; eventType: string; payload: string; attempt: number;
      };
      await webhooks.deliverAttempt(webhookId, eventType, payload, attempt);
    },
    { connection },
  );

  const emailWorker = new Worker(
    QUEUE_EMAIL_SEND,
    async (job) => {
      const { emailMessageId } = job.data as { emailMessageId: string };
      await email.sendNow(emailMessageId);
    },
    { connection },
  );

  for (const [name, w] of Object.entries({ assignWorker, webhookWorker, emailWorker })) {
    w.on('failed', (job, err) => {
      logger.warn(`${name} job ${job?.id ?? '?'} failed: ${err.message}`);
    });
    w.on('error', (err) => logger.error(`${name} error: ${err.message}`));
  }

  // Campaign scheduler + completion tick every 30 seconds.
  const tick = async () => {
    try {
      await campaigns.tick();
    } catch (err) {
      logger.warn(`campaign tick failed: ${err instanceof Error ? err.message : 'unknown'}`);
    }
  };
  await tick();
  const interval = setInterval(() => void tick(), 30_000);

  const shutdown = async () => {
    logger.log('Shutting down worker…');
    clearInterval(interval);
    await Promise.allSettled([
      assignWorker.close(),
      webhookWorker.close(),
      emailWorker.close(),
      connection.quit(),
      ctx.close(),
    ]);
    process.exit(0);
  };
  process.on('SIGTERM', () => void shutdown());
  process.on('SIGINT', () => void shutdown());
  logger.log('Worker started: sms-assign, webhook-delivery, email-send, campaign tick (30s)');
}

void bootstrap();
