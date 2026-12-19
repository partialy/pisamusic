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
  skewPpm: number;
  bestRttUs: number;
  lastRttUs: number;
}

/**
 * 单调时钟同步滤波器（支持晶振频偏 Clock Skew 估算）：
 * - 滑动窗口保留最近 20 次样本；
 * - 选取 RTT 最小的 6 次样本抑制排队尖峰；
 * - 时间跨度 >= 4s 时通过最小二乘（OLS）估算 ±250ppm 晶振频偏，消除长时漂移。
 */
export class MonotonicClockFilter {
  private readonly windowSize: number;
  private readonly bestCount: number;
  private readonly minCalibratedSamples: number;
  private readonly smoothingAlpha: number;

  private samples: ClockSampleRecord[] = [];
  private anchorClientUs = 0;
  private anchorOffsetUs = 0;
  private skewPpm = 0;
  private calibrated = false;
  private lastRttUs = 0;

  constructor(options?: {
    windowSize?: number;
    bestCount?: number;
    minCalibratedSamples?: number;
    smoothingAlpha?: number;
  }) {
    this.windowSize = options?.windowSize ?? 20;
    this.bestCount = options?.bestCount ?? 6;
    this.minCalibratedSamples = options?.minCalibratedSamples ?? 3;
    this.smoothingAlpha = options?.smoothingAlpha ?? 0.25;
  }

  reset(): void {
    this.samples = [];
    this.anchorClientUs = 0;
    this.anchorOffsetUs = 0;
    this.skewPpm = 0;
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
    const medianOffsetUs =
      sortedOffsets.length % 2 === 1
        ? sortedOffsets[mid]
        : Math.round((sortedOffsets[mid - 1] + sortedOffsets[mid]) / 2);

    if (!this.calibrated) {
      this.anchorClientUs = cRecvUs;
      this.anchorOffsetUs = medianOffsetUs;
      if (this.samples.length >= this.minCalibratedSamples) {
        this.calibrated = true;
      }
      return this.snapshot();
    }

    // 预测当前时刻的既有偏移（含频偏补偿），若发生 >50ms 突跳则直接重锁并清零频偏
    const predictedNow = this.offsetAtClientUs(cRecvUs);
    if (Math.abs(medianOffsetUs - predictedNow) > 50_000) {
      this.anchorClientUs = cRecvUs;
      this.anchorOffsetUs = medianOffsetUs;
      this.skewPpm = 0;
      return this.snapshot();
    }

    let targetNow = medianOffsetUs;
    if (best.length >= 4) {
      let minT = Infinity;
      let maxT = -Infinity;
      for (const s of best) {
        if (s.recordedAtUs < minT) minT = s.recordedAtUs;
        if (s.recordedAtUs > maxT) maxT = s.recordedAtUs;
      }
      if (maxT - minT >= 4_000_000) {
        const t0 = minT;
        let sumT = 0;
        let sumO = 0;
        for (const s of best) {
          sumT += s.recordedAtUs - t0;
          sumO += s.offsetUs;
        }
        const meanT = sumT / best.length;
        const meanO = sumO / best.length;
        let num = 0;
        let den = 0;
        for (const s of best) {
          const dt = (s.recordedAtUs - t0) - meanT;
          num += dt * (s.offsetUs - meanO);
          den += dt * dt;
        }
        if (den > 0) {
          const slope = num / den; // us per us
          const rawSkewPpm = Math.max(-250, Math.min(250, slope * 1_000_000));
          this.skewPpm += 0.2 * (rawSkewPpm - this.skewPpm);
          targetNow = Math.round(meanO + slope * ((cRecvUs - t0) - meanT));
        }
      }
    }

    this.anchorOffsetUs = Math.round(
      predictedNow + this.smoothingAlpha * (targetNow - predictedNow),
    );
    this.anchorClientUs = cRecvUs;
    return this.snapshot();
  }

  offsetAtClientUs(clientNowUs?: number): number {
    if (!this.calibrated || clientNowUs === undefined || this.skewPpm === 0) {
      return this.anchorOffsetUs;
    }
    return this.anchorOffsetUs + Math.round((clientNowUs - this.anchorClientUs) * this.skewPpm * 1e-6);
  }

  /** 将主设备单调时钟目标出声点换算为子设备本地单调时钟 */
  hostToClientUs(playAtHostUs: bigint, deviceOffsetMs = 0, clientNowUs?: number): number {
    return Number(playAtHostUs) - this.offsetAtClientUs(clientNowUs) + Math.round(deviceOffsetMs * 1000);
  }

  clientToHostUs(clientNowUs: number): number {
    return clientNowUs + this.offsetAtClientUs(clientNowUs);
  }

  snapshot(): ClockFilterSnapshot {
    const bestRttUs =
      this.samples.length > 0 ? Math.min(...this.samples.map((s) => s.rttUs)) : 0;
    return {
      calibrated: this.calibrated,
      sampleCount: this.samples.length,
      offsetUs: this.anchorOffsetUs,
      skewPpm: Number(this.skewPpm.toFixed(2)),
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
 * 亚毫秒死区 + 连续微调比例增益（±0.005%~±0.1%）：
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
  const deadband = Math.min(
    LAN_LINK_SYNC_BOUNDS.deadbandMaxMs,
    driftToleranceMs * LAN_LINK_SYNC_BOUNDS.deadbandToleranceRatio,
  );
  const excess = Math.max(0, Math.abs(driftMs) - deadband);
  const maxDelta = LAN_LINK_SYNC_BOUNDS.softResampleMaxDeltaRatio; // 0.001 (0.1%)
  const delta = Math.min(maxDelta, Math.max(0.00005, excess * 0.0003));
  const signed = driftMs > 0 ? 1 + delta : 1 - delta;
  return { zone, playbackRate: Number(signed.toFixed(6)), hardResync: false };
}

/** Node 侧高精度单调时钟（微秒） */
export function nowMonotonicUs(): number {
  return Number(process.hrtime.bigint() / 1000n);
}
