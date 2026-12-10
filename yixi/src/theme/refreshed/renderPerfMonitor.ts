/**
 * 渲染性能监控器（按渲染器统计 JS 耗时、实测帧率与每秒 CPU 占用占比）
 * - 关闭态为单次布尔判断，零计时与内存开销；
 * - 开启态按滚动时间窗口（默认 500ms）聚合并按每秒总耗时降序排行，直观定位最吃性能的渲染环节。
 */

export interface RenderPerfSample {
  id: string;
  label: string;
  category: "main-player" | "app" | "mini-bar" | "lyric";
  fps: number;
  avgMs: number;
  maxMs: number;
  /** 换算为每秒消耗毫秒数（1000ms = 占满 1 个 CPU 逻辑核 JS 线程） */
  msPerSec: number;
  /** 占当前已统计渲染总 JS 耗时的百分比 */
  sharePercent: number;
  calls: number;
}

export interface RenderPerfSnapshot {
  windowMs: number;
  totalMsPerSec: number;
  items: RenderPerfSample[];
}

interface BucketState {
  id: string;
  label: string;
  category: RenderPerfSample["category"];
  calls: number;
  totalMs: number;
  maxMs: number;
}

export class RenderPerfMonitor {
  private active = false;
  private buckets = new Map<string, BucketState>();
  private windowStartMs = 0;

  get isEnabled(): boolean {
    return this.active;
  }

  setEnabled(enabled: boolean, nowMs = Date.now()): void {
    if (this.active === enabled) return;
    this.active = enabled;
    this.reset(nowMs);
  }

  reset(nowMs = Date.now()): void {
    this.buckets.clear();
    this.windowStartMs = nowMs;
  }

  measure<T>(
    id: string,
    label: string,
    category: RenderPerfSample["category"],
    fn: () => T
  ): T {
    if (!this.active) return fn();
    const start = performance.now();
    try {
      return fn();
    } finally {
      this.record(id, label, category, performance.now() - start);
    }
  }

  record(
    id: string,
    label: string,
    category: RenderPerfSample["category"],
    durationMs: number
  ): void {
    if (!this.active) return;
    const safeMs = Number.isFinite(durationMs) && durationMs >= 0 ? durationMs : 0;
    let bucket = this.buckets.get(id);
    if (!bucket) {
      bucket = { id, label, category, calls: 0, totalMs: 0, maxMs: 0 };
      this.buckets.set(id, bucket);
    }
    bucket.calls += 1;
    bucket.totalMs += safeMs;
    if (safeMs > bucket.maxMs) {
      bucket.maxMs = safeMs;
    }
  }

  flushSnapshot(nowMs = Date.now()): RenderPerfSnapshot {
    const elapsedMs = Math.max(100, nowMs - (this.windowStartMs || nowMs - 500));
    const sec = elapsedMs / 1000;
    const rawItems: Omit<RenderPerfSample, "sharePercent">[] = [];
    let totalMsPerSec = 0;

    for (const bucket of this.buckets.values()) {
      if (bucket.calls <= 0) continue;
      const msPerSec = bucket.totalMs / sec;
      totalMsPerSec += msPerSec;
      rawItems.push({
        id: bucket.id,
        label: bucket.label,
        category: bucket.category,
        fps: Math.round(bucket.calls / sec),
        avgMs: Number((bucket.totalMs / bucket.calls).toFixed(2)),
        maxMs: Number(bucket.maxMs.toFixed(2)),
        msPerSec: Number(msPerSec.toFixed(1)),
        calls: bucket.calls,
      });
    }

    const items: RenderPerfSample[] = rawItems
      .map((item) => ({
        ...item,
        sharePercent:
          totalMsPerSec > 0 ? Number(((item.msPerSec / totalMsPerSec) * 100).toFixed(1)) : 0,
      }))
      .sort((a, b) => b.msPerSec - a.msPerSec);

    this.buckets.clear();
    this.windowStartMs = nowMs;

    return {
      windowMs: elapsedMs,
      totalMsPerSec: Number(totalMsPerSec.toFixed(1)),
      items,
    };
  }
}

export const renderPerfMonitor = new RenderPerfMonitor();
