import { createStore } from './store.mjs';

const INTERVAL_MS = Number(process.env.WORKER_POLL_MS || 5000);
const store = createStore({ filePath: process.env.STORE_FILE_PATH || './data/alo-gateway-store.json' });

export function runRetrySweep(targetStore = store) {
  const now = Date.now();
  let requeued = 0;
  let expired = 0;
  for (const job of targetStore.state.messageJobs) {
    if (job.state === 'RETRY_QUEUED' && new Date(job.nextAttemptAt).getTime() <= now) {
      if (job.attempts >= job.maxAttempts) {
        job.state = 'FAILED';
        targetStore.recordMessageEvent(job.messageId, 'PERMANENTLY_FAILED', 'Retry budget exhausted');
        expired += 1;
      } else {
        job.state = 'QUEUED';
        requeued += 1;
      }
    }
  }
  if (requeued > 0 || expired > 0) targetStore.persist();
  return { requeued, expired };
}

console.log(`ALO Gateway worker started (interval=${INTERVAL_MS}ms)`);
setInterval(() => {
  const res = runRetrySweep(store);
  if (res.requeued > 0 || res.expired > 0) {
    console.log(`Worker sweep: requeued=${res.requeued}, permanently_failed=${res.expired}`);
  }
}, INTERVAL_MS);
