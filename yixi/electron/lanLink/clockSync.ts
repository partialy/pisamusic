import {
  LAN_LINK_SYNC_BOUNDS,
  classifyDriftZone,
  computeClockSample,
  type LanLinkDriftZone,
} from "./protocol";

export interface ClockSampleRecord {
  rttUs: number;
  offsetUs: number;
  recordedAtUs: number;
}

export interface ClockFilterSnapshot {
  calibrated: boolean;
  sampleCount: number;
  offsetUs: number;
  bestRttUs: number;
  lastRttUs: number;
}

/**
 * 单调时钟同步滤波器：
 * - 滑动窗口保留最近 10 次样本；
 * - 选取 RTT 最小的 3 次样本取中位数，过滤 Wi-Fi 突发排队尖峰；
 * - 校准阶段立即收敛，稳态阶段一阶低通平滑避免时钟跳变。
 */
export class MonotonicClockFilter {
  private readonly windowSize: number;
  private readonly bestCount: number;
  private readonly minCalibratedSamples: number;
  private readonly smoothingAlpha: number;

  private samples: ClockSampleRecord[] = [];
  private filteredOffsetUs = 0;
  private calibrated = false;
  private lastRttUs = 0;

  constructor(options?: {
    windowSize?: number;
    bestCount?: number;
    minCalibratedSamples?: number;
    smoothingAlpha?: number;
  }) {
    this.windowSize = options?.windowSize ?? 10;
    this.bestCount = options?.bestCount ?? 3;
    this.minCalibratedSamples = options?.minCalibratedSamples ?? 3;
    this.smoothingAlpha = options?.smoothingAlpha ?? 0.25;
  }

  reset(): void {
    this.samples = [];
    this.filteredOffsetUs = 0;
    this.calibrated = false;
    this.lastRttUs = 0;
  }

  addTimestampExchange(
    cSendUs: number,
    hRecvUs: number,
    hSendUs: number,
    cRecvUs: number,
  ): ClockFilterSnapshot {
    const { rttUs, offsetUs } = computeClockSample(cSendUs, hRecvUs, hSendUs, cRecvUs);
    this.lastRttUs = rttUs;
    this.samples.push({ rttUs, offsetUs, recordedAtUs: cRecvUs });
    if (this.samples.length > this.windowSize) {
      this.samples.shift();
    }

    const best = [...this.samples]
      .sort((a, b) => a.rttUs - b.rttUs)
      .slice(0, Math.min(this.bestCount, this.samples.length));

    const sortedOffsets = best.map((s) => s.offsetUs).sort((a, b) => a - b);
    const mid = Math.floor(sortedOffsets.length / 2);
    const targetOffsetUs =
      sortedOffsets.length % 2 === 1
        ? sortedOffsets[mid]
        : Math.round((sortedOffsets[mid - 1] + sortedOffsets[mid]) / 2);

    if (!this.calibrated) {
      this.filteredOffsetUs = targetOffsetUs;
      if (this.samples.length >= this.minCalibratedSamples) {
        this.calibrated = true;
      }
    } else {
      // 若时钟出现极大异常跳变（>50ms，如系统休眠恢复）则直接重锁，否则低通平滑
      if (Math.abs(targetOffsetUs - this.filteredOffsetUs) > 50_000) {
        this.filteredOffsetUs = targetOffsetUs;
      } else {
        this.filteredOffsetUs = Math.round(
          this.filteredOffsetUs + this.smoothingAlpha * (targetOffsetUs - this.filteredOffsetUs),
        );
      }
    }

    return this.snapshot();
  }

  /** 将主设备单调时钟目标出声点换算为子设备本地单调时钟 */
  hostToClientUs(playAtHostUs: bigint, deviceOffsetMs = 0): number {
    return Number(playAtHostUs) - this.filteredOffsetUs + Math.round(deviceOffsetMs * 1000);
  }

  clientToHostUs(clientNowUs: number): number {
    return clientNowUs + this.filteredOffsetUs;
  }

  snapshot(): ClockFilterSnapshot {
    const bestRttUs =
      this.samples.length > 0 ? Math.min(...this.samples.map((s) => s.rttUs)) : 0;
    return {
      calibrated: this.calibrated,
      sampleCount: this.samples.length,
      offsetUs: this.filteredOffsetUs,
      bestRttUs,
      lastRttUs: this.lastRttUs,
    };
  }
}

export interface DriftControlAction {
  zone: LanLinkDriftZone;
  /** 建议消费速率倍率：1.0 为原速，>1.0 加速追赶，<1.0 减速等待 */
  playbackRate: number;
  /** 是否触发硬纠偏（跨 5ms crossfade 丢帧或补静音） */
  hardResync: boolean;
}

/**
 * 三段式无感纠偏计算：
 * - driftMs > 0 表示本地实际播放滞后于目标（需要加快消费 / 丢帧追赶）
 * - driftMs < 0 表示本地实际播放超前于目标（需要放慢消费 / 补静音等待）
 */
export function computeDriftControl(
  driftMs: number,
  driftToleranceMs: number,
): DriftControlAction {
  const zone = classifyDriftZone(driftMs, driftToleranceMs);
  if (zone === "DEADBAND") {
    return { zone, playbackRate: 1.0, hardResync: false };
  }
  if (zone === "HARD_RESYNC") {
    return { zone, playbackRate: 1.0, hardResync: true };
  }
  const maxDelta = LAN_LINK_SYNC_BOUNDS.softResampleMaxDeltaRatio; // 0.008 (0.8%)
  const ratio = Math.min(1, Math.abs(driftMs) / Math.max(1, driftToleranceMs));
  const delta = Math.max(0.002, ratio * maxDelta);
  const signed = driftMs > 0 ? 1 + delta : 1 - delta;
  return { zone, playbackRate: Number(signed.toFixed(5)), hardResync: false };
}

/** Node 侧高精度单调时钟（微秒） */
export function nowMonotonicUs(): number {
  return Number(process.hrtime.bigint() / 1000n);
}
