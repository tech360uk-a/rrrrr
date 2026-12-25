import { Injectable, OnModuleDestroy } from '@nestjs/common';
import { Queue } from 'bullmq';
import IORedis from 'ioredis';

export const QUEUE_SMS_ASSIGN = 'sms-assign';
export const QUEUE_WEBHOOK_DELIVERY = 'webhook-delivery';
export const QUEUE_EMAIL_SEND = 'email-send';

/** BullMQ producer side. Worker processes (src/worker.ts) consume these queues. */
@Injectable()
export class QueuesService implements OnModuleDestroy {
  private readonly connection: IORedis;
  readonly smsAssign: Queue;
  readonly webhookDelivery: Queue;
  readonly emailSend: Queue;

  constructor() {
    const url = process.env.REDIS_URL ?? 'redis://localhost:6379';
    this.connection = new IORedis(url, { maxRetriesPerRequest: null });
    this.smsAssign = new Queue(QUEUE_SMS_ASSIGN, { connection: this.connection });
    this.webhookDelivery = new Queue(QUEUE_WEBHOOK_DELIVERY, { connection: this.connection });
    this.emailSend = new Queue(QUEUE_EMAIL_SEND, { connection: this.connection });
  }

  async enqueueAssign(messageId: string): Promise<void> {
    await this.smsAssign.add('assign', { messageId }, { removeOnComplete: 100, removeOnFail: 100 });
  }

  async enqueueAssignDelayed(messageId: string, delayMs: number): Promise<void> {
    await this.smsAssign.add(
      'assign',
      { messageId },
      { delay: delayMs, removeOnComplete: 100, removeOnFail: 100 },
    );
  }

  async enqueueWebhook(
    webhookId: string,
    eventType: string,
    payload: string,
    attempt: number,
    delayMs = 0,
  ): Promise<void> {
    await this.webhookDelivery.add(
      'deliver',
      { webhookId, eventType, payload, attempt },
      { delay: delayMs, removeOnComplete: 100, removeOnFail: 100 },
    );
  }

  async enqueueEmail(emailMessageId: string): Promise<void> {
    await this.emailSend.add('send', { emailMessageId }, { removeOnComplete: 100, removeOnFail: 100 });
  }

  async ping(): Promise<boolean> {
    try {
      return (await this.connection.ping()) === 'PONG';
    } catch {
      return false;
    }
  }

  async onModuleDestroy(): Promise<void> {
    await Promise.allSettled([
      this.smsAssign.close(),
      this.webhookDelivery.close(),
      this.emailSend.close(),
      this.connection.quit(),
    ]);
  }
}
