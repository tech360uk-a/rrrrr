import { Injectable } from '@nestjs/common';

/** In-memory sliding-window limiter (single-instance first line of defence;
 *  keys must be non-sensitive identifiers or hashes, never raw secrets). */
@Injectable()
export class RateLimitService {
  private readonly windows = new Map<string, { start: number; count: number }>();

  /** Returns true when allowed; records the hit when allowed. */
  tryAcquire(key: string, max: number, windowMs: number, now = Date.now()): boolean {
    const w = this.windows.get(key);
    if (!w || now - w.start >= windowMs) {
      this.windows.set(key, { start: now, count: 1 });
      return true;
    }
    if (w.count >= max) return false;
    w.count++;
    return true;
  }

  reset(key: string): void {
    this.windows.delete(key);
  }
}
