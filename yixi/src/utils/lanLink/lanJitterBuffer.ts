import {
  LAN_LINK_AUDIO,
  LAN_LINK_BINARY,
  LAN_LINK_SYNC_BOUNDS,
  classifyDriftZone,
  type LanLinkBinaryFrame,
  type LanLinkDriftZone,
  type LanLinkSyncState,
} from "../../../electron/lanLink/protocol";

export interface LanJitterRenderMetrics {
  syncState: LanLinkSyncState;
  driftMs: number;
  bufferFillMs: number;
  playbackRate: number;
  droppedFrames: number;
  underruns: number;
  hardResyncCount: number;
}

export function computeDriftControlLocal(
  driftMs: number,
  driftToleranceMs: number,
): { zone: LanLinkDriftZone; playbackRate: number; hardResync: boolean } {
  const zone = classifyDriftZone(driftMs, driftToleranceMs);
  if (zone === "DEADBAND") return { zone, playbackRate: 1.0, hardResync: false };
  if (zone === "HARD_RESYNC") return { zone, playbackRate: 1.0, hardResync: true };
  const ratio = Math.min(1, Math.abs(driftMs) / Math.max(1, driftToleranceMs));
  const delta = Math.max(0.002, ratio * LAN_LINK_SYNC_BOUNDS.softResampleMaxDeltaRatio);
  const playbackRate = driftMs > 0 ? 1 + delta : 1 - delta;
  return { zone, playbackRate, hardResync: false };
}

/**
 * 轻量流式立体声线性重采样器（纯 TS，可直接在 Vitest 中验证）。
 */
export class LanPcmResampler {
  public readonly inputRate: number;
  public readonly outputRate: number;
  private hasPrev = false;
  private prevL = 0;
  private prevR = 0;
  private phase = 0;

  constructor(inputRate: number, outputRate: number) {
    if (inputRate <= 0 || outputRate <= 0) {
      throw new Error("Sample rates must be positive");
    }
    this.inputRate = inputRate;
    this.outputRate = outputRate;
  }

  reset(): void {
    this.hasPrev = false;
    this.prevL = 0;
    this.prevR = 0;
    this.phase = 0;
  }

  pushStereo(
    l: number,
    r: number,
    rateMultiplier: number,
    emit: (outL: number, outR: number) => void,
  ): void {
    const clamp = (v: number) => Math.max(-1, Math.min(1, v));
    if (
      this.inputRate === this.outputRate &&
      rateMultiplier === 1 &&
      !this.hasPrev &&
      this.phase === 0
    ) {
      emit(clamp(l), clamp(r));
      return;
    }
    const step = (this.inputRate / this.outputRate) * rateMultiplier;
    if (!this.hasPrev) {
      this.prevL = l;
      this.prevR = r;
      this.hasPrev = true;
      this.phase = 0;
      emit(clamp(l), clamp(r));
      this.phase += step;
      return;
    }
    while (this.phase <= 1) {
      const t = Math.max(0, Math.min(1, this.phase));
      emit(clamp(this.prevL + (l - this.prevL) * t), clamp(this.prevR + (r - this.prevR) * t));
      this.phase += step;
    }
    this.phase -= 1;
    this.prevL = l;
    this.prevR = r;
  }
}

/**
 * 1Hz / 1kHz / 15ms 节拍校准脉冲发生器，辅助用户听觉对齐多端设备偏移。
 */
export class LanCalibrationPulseGenerator {
  private readonly sampleRate: number;
  private readonly frequencyHz: number;
  private readonly amplitude: number;
  private readonly intervalSamples: number;
  private readonly pulseSamples: number;
  private cursor = 0;

  constructor(
    sampleRate = LAN_LINK_AUDIO.sampleRate,
    intervalMs = 1000,
    pulseDurationMs = 15,
    frequencyHz = 1000,
    amplitude = 0.28,
  ) {
    this.sampleRate = sampleRate;
    this.frequencyHz = frequencyHz;
    this.amplitude = amplitude;
    this.intervalSamples = Math.floor((sampleRate * intervalMs) / 1000);
    this.pulseSamples = Math.floor((sampleRate * pulseDurationMs) / 1000);
  }

  reset(): void {
    this.cursor = 0;
  }

  nextSample(): number {
    const pos = this.cursor;
    this.cursor = pos + 1 >= this.intervalSamples ? 0 : pos + 1;
    if (pos >= this.pulseSamples) return 0;
    const env =
      pos < 64
        ? pos / 64
        : pos > this.pulseSamples - 128
          ? Math.max(0, this.pulseSamples - pos) / 128
          : 1;
    return Math.sin((2 * Math.PI * this.frequencyHz * pos) / this.sampleRate) * this.amplitude * env;
  }
}

/**
 * 桌面端 PCM 抖动缓冲 + 三段式闭环纠偏器（与 Android LanJitterBuffer 对称）。
 */
export class LanJitterBuffer {
  private readonly sampleRate: number;
  private readonly usPerSample: number;
  private readonly cap: number;
  private readonly crossfadeSamples: number;

  private leftRing: Float32Array;
  private rightRing: Float32Array;
  private readIdx = 0;
  private writeIdx = 0;
  private available = 0;

  private hasHeadTime = false;
  private headPlayAtClientUs = 0;
  private resamplerPhase = 0;

  private fadeRemaining = 0;
  private lastOutL = 0;
  private lastOutR = 0;

  private startedPlayback = false;
  private droppedFrames = 0;
  private underruns = 0;
  private hardResyncCount = 0;
  private lastDriftMs = 0;
  private lastPlaybackRate = 1;
  private syncState: LanLinkSyncState = "BUFFERING";

  constructor(sampleRate = LAN_LINK_AUDIO.sampleRate, maxBufferMs = 1200) {
    this.sampleRate = sampleRate;
    this.usPerSample = 1_000_000 / sampleRate;
    this.cap = Math.floor((sampleRate * maxBufferMs) / 1000);
    this.crossfadeSamples = Math.floor((sampleRate * 5) / 1000);
    this.leftRing = new Float32Array(this.cap);
    this.rightRing = new Float32Array(this.cap);
  }

  get availableSamples(): number {
    return this.available;
  }

  clear(): void {
    this.readIdx = 0;
    this.writeIdx = 0;
    this.available = 0;
    this.hasHeadTime = false;
    this.headPlayAtClientUs = 0;
    this.resamplerPhase = 0;
    this.fadeRemaining = 0;
    this.startedPlayback = false;
    this.lastDriftMs = 0;
    this.lastPlaybackRate = 1;
    this.syncState = "BUFFERING";
  }

  pushFrame(frame: LanLinkBinaryFrame, playAtClientUs: number): void {
    const sampleCount = frame.header.sampleCount;
    const payload = frame.payload;
    if (sampleCount <= 0 || payload.byteLength < sampleCount * 4) return;

    const isDiscontinuous = (frame.header.flags & LAN_LINK_BINARY.flag.DISCONTINUITY) !== 0;
    if (this.available === 0 || isDiscontinuous) {
      if (isDiscontinuous) {
        if (this.available > 0) {
          this.clearSamplesOnly();
        }
        this.startedPlayback = false;
      } else if (
        this.startedPlayback &&
        this.hasHeadTime &&
        Math.abs(playAtClientUs - this.headPlayAtClientUs) > 100_000
      ) {
        this.startedPlayback = false;
      }
      this.hasHeadTime = true;
      this.headPlayAtClientUs = playAtClientUs;
      this.resamplerPhase = 0;
    } else if (this.hasHeadTime) {
      const expectedTailUs = this.headPlayAtClientUs + this.available * this.usPerSample;
      const tailDeltaUs = playAtClientUs - expectedTailUs;
      if (Math.abs(tailDeltaUs) > 500_000) {
        this.clearSamplesOnly();
        this.startedPlayback = false;
        this.hasHeadTime = true;
        this.headPlayAtClientUs = playAtClientUs;
      } else if (Math.abs(tailDeltaUs) > 500) {
        this.headPlayAtClientUs += tailDeltaUs * 0.3;
      }
    }

    const overflow = this.available + sampleCount - this.cap;
    if (overflow > 0) {
      this.discardSamples(overflow);
      this.droppedFrames++;
    }

    const view = new DataView(payload.buffer, payload.byteOffset, payload.byteLength);
    let off = 0;
    for (let i = 0; i < sampleCount; i++) {
      this.leftRing[this.writeIdx] = view.getInt16(off, true) / 32768;
      this.rightRing[this.writeIdx] = view.getInt16(off + 2, true) / 32768;
      off += 4;
      this.writeIdx++;
      if (this.writeIdx === this.cap) this.writeIdx = 0;
    }
    this.available += sampleCount;
  }

  render(
    outL: Float32Array,
    outR: Float32Array,
    clockNowUs: number,
    hardwareOutputLatencyUs: number,
    driftToleranceMs: number,
    muted: boolean,
    volume: number,
  ): LanJitterRenderMetrics {
    const count = Math.min(outL.length, outR.length);
    const actualOutAtUs = clockNowUs + hardwareOutputLatencyUs;
    const gain = muted ? 0 : Math.max(0, Math.min(1, volume));

    if (this.available === 0 || !this.hasHeadTime) {
      if (this.startedPlayback) {
        this.underruns++;
        this.resetPlaybackOnUnderrun();
      }
      outL.fill(0, 0, count);
      outR.fill(0, 0, count);
      this.lastOutL = 0;
      this.lastOutR = 0;
      this.syncState = "BUFFERING";
      return this.metrics();
    }

    const driftUs = actualOutAtUs - this.headPlayAtClientUs;
    const driftMs = driftUs / 1000;

    if (!this.startedPlayback) {
      if (this.headPlayAtClientUs - actualOutAtUs > 2_000_000) {
        this.clearSamplesOnly();
        this.lastDriftMs = 0;
        outL.fill(0, 0, count);
        outR.fill(0, 0, count);
        this.syncState = "BUFFERING";
        return this.metrics();
      }
      if (actualOutAtUs + count * this.usPerSample < this.headPlayAtClientUs) {
        this.lastDriftMs = 0;
        outL.fill(0, 0, count);
        outR.fill(0, 0, count);
        this.syncState = "BUFFERING";
        return this.metrics();
      }
      const waitSamples = Math.max(
        0,
        Math.min(count, Math.round((this.headPlayAtClientUs - actualOutAtUs) / this.usPerSample)),
      );
      for (let i = 0; i < waitSamples; i++) {
        outL[i] = 0;
        outR[i] = 0;
      }
      this.startedPlayback = true;
      this.lastDriftMs = 0;
      this.syncState = "SYNCED";
      this.lastPlaybackRate = 1;
      this.renderFromRing(outL, outR, waitSamples, count - waitSamples, 1, gain);
      return this.metrics();
    }

    this.lastDriftMs = driftMs;

    const action = computeDriftControlLocal(driftMs, driftToleranceMs);
    this.lastPlaybackRate = action.playbackRate;

    if (action.hardResync) {
      this.hardResyncCount++;
      this.syncState = "RESYNCING";
      this.fadeRemaining = this.crossfadeSamples;
      const sampleError = Math.round(driftUs / this.usPerSample);
      if (sampleError > 0) {
        const drop = Math.max(0, Math.min(this.available - 1, sampleError));
        if (drop > 0) {
          this.discardSamples(drop);
          this.droppedFrames += Math.max(1, Math.floor(drop / LAN_LINK_AUDIO.samplesPerChannelPerFrame));
        }
        this.lastDriftMs = (actualOutAtUs - this.headPlayAtClientUs) / 1000;
        this.renderFromRing(outL, outR, 0, count, 1, gain);
      } else {
        const pad = Math.min(count, Math.abs(sampleError));
        for (let i = 0; i < pad; i++) {
          outL[i] = 0;
          outR[i] = 0;
        }
        if (pad < count) {
          this.renderFromRing(outL, outR, pad, count - pad, 1, gain);
        }
        this.lastDriftMs = (actualOutAtUs + pad * this.usPerSample - this.headPlayAtClientUs) / 1000;
      }
      return this.metrics();
    }

    this.syncState = "SYNCED";
    this.renderFromRing(outL, outR, 0, count, action.playbackRate, gain);
    return this.metrics();
  }

  private renderFromRing(
    outL: Float32Array,
    outR: Float32Array,
    start: number,
    count: number,
    rate: number,
    gain: number,
  ): void {
    let hitUnderrun = false;
    for (let i = 0; i < count; i++) {
      const idx = start + i;
      if (this.available === 0) {
        hitUnderrun = true;
        outL.fill(0, idx, start + count);
        outR.fill(0, idx, start + count);
        this.lastOutL = 0;
        this.lastOutR = 0;
        break;
      }
      if (rate === 1 && this.resamplerPhase === 0) {
        const l = this.leftRing[this.readIdx] * gain;
        const r = this.rightRing[this.readIdx] * gain;
        this.readIdx++;
        if (this.readIdx === this.cap) this.readIdx = 0;
        this.available--;
        this.headPlayAtClientUs += this.usPerSample;
        this.writeWithFade(outL, outR, idx, l, r);
        continue;
      }

      if (this.available < 2) {
        const l = this.leftRing[this.readIdx] * gain;
        const r = this.rightRing[this.readIdx] * gain;
        this.readIdx++;
        if (this.readIdx === this.cap) this.readIdx = 0;
        this.available = 0;
        this.headPlayAtClientUs += this.usPerSample;
        this.resamplerPhase = 0;
        this.writeWithFade(outL, outR, idx, l, r);
        continue;
      }

      const nextIdx = this.readIdx + 1 === this.cap ? 0 : this.readIdx + 1;
      const t = this.resamplerPhase;
      const l = (this.leftRing[this.readIdx] + (this.leftRing[nextIdx] - this.leftRing[this.readIdx]) * t) * gain;
      const r = (this.rightRing[this.readIdx] + (this.rightRing[nextIdx] - this.rightRing[this.readIdx]) * t) * gain;
      this.writeWithFade(outL, outR, idx, l, r);

      this.resamplerPhase += rate;
      const adv = Math.floor(this.resamplerPhase);
      if (adv > 0) {
        const actual = Math.min(this.available, adv);
        this.readIdx = (this.readIdx + actual) % this.cap;
        this.available -= actual;
        this.headPlayAtClientUs += actual * this.usPerSample;
        this.resamplerPhase -= adv;
      }
    }
    if (hitUnderrun) {
      this.underruns++;
      this.resetPlaybackOnUnderrun();
      this.syncState = "BUFFERING";
    }
  }

  private resetPlaybackOnUnderrun(): void {
    this.startedPlayback = false;
    this.hasHeadTime = false;
    this.headPlayAtClientUs = 0;
    this.resamplerPhase = 0;
    this.fadeRemaining = 0;
    this.lastDriftMs = 0;
    this.lastPlaybackRate = 1;
  }

  private writeWithFade(outL: Float32Array, outR: Float32Array, idx: number, targetL: number, targetR: number): void {
    let fL = targetL;
    let fR = targetR;
    if (this.fadeRemaining > 0) {
      const a = 1 - this.fadeRemaining / this.crossfadeSamples;
      fL = this.lastOutL + (targetL - this.lastOutL) * a;
      fR = this.lastOutR + (targetR - this.lastOutR) * a;
      this.fadeRemaining--;
    }
    this.lastOutL = fL;
    this.lastOutR = fR;
    outL[idx] = fL;
    outR[idx] = fR;
  }

  private discardSamples(count: number): void {
    const actual = Math.min(this.available, count);
    if (actual <= 0) return;
    this.readIdx = (this.readIdx + actual) % this.cap;
    this.available -= actual;
    this.headPlayAtClientUs += actual * this.usPerSample;
  }

  private clearSamplesOnly(): void {
    this.readIdx = 0;
    this.writeIdx = 0;
    this.available = 0;
    this.hasHeadTime = false;
    this.headPlayAtClientUs = 0;
    this.resamplerPhase = 0;
  }

  private metrics(): LanJitterRenderMetrics {
    return {
      syncState: this.syncState,
      driftMs: this.lastDriftMs,
      bufferFillMs: Math.floor((this.available * 1000) / this.sampleRate),
      playbackRate: this.lastPlaybackRate,
      droppedFrames: this.droppedFrames,
      underruns: this.underruns,
      hardResyncCount: this.hardResyncCount,
    };
  }
}
