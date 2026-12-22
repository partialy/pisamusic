import type { DesktopLyricClockSync } from "../../src/types/desktopLyric";
import {normalizeMediaPlaybackRate} from "../../src/player/playbackTuning";

export interface PlaybackClock {
  /** 返回 true 表示发生了硬跳转/不连续/速率变化/超阈值吸附；false 表示平滑漂移吸收。 */
  sync(input: DesktopLyricClockSync, receivedAtMs: number): boolean;
  now(frameNowMs: number): number;
  getPlaybackRate(): number;
}

const DRIFT_SNAP_THRESHOLD_MS = 120;
const DRIFT_ABSORPTION_DURATION_MS = 180;
const IMMEDIATE_DRIFT_RATIO = 0.15;

export class DesktopLyricPlaybackClock implements PlaybackClock {
  private basePositionMs = 0;
  private baseReceivedAtMs = 0;
  private isPlaying = false;
  private playbackRate = 1;
  private driftOffset = 0;
  private driftStartTime = 0;
  private driftDuration = 0;
  private lastReturnedPosMs = 0;
  private hasReturnedPos = false;

  sync(input: DesktopLyricClockSync, receivedAtMs: number): boolean {
    const position = Math.max(0, Number.isFinite(input.positionMs) ? input.positionMs : 0);
    const rate = normalizeMediaPlaybackRate(input.playbackRate);
    const rateChanged = rate !== this.playbackRate;
    const wasPlaying = this.isPlaying;
    this.playbackRate = rate;
    this.isPlaying = Boolean(input.isPlaying);
    const wasPlayingChanged = wasPlaying !== this.isPlaying;

    if (input.discontinuity || rateChanged || !this.isPlaying || wasPlayingChanged) {
      this.basePositionMs = position;
      this.baseReceivedAtMs = receivedAtMs;
      this.driftOffset = 0;
      this.driftDuration = 0;
      this.driftStartTime = 0;
      this.lastReturnedPosMs = position;
      this.hasReturnedPos = true;
      return true;
    }

    const currentEst =
      this.basePositionMs + Math.max(0, receivedAtMs - this.baseReceivedAtMs) * this.playbackRate;
    const diff = position - currentEst;

    if (Math.abs(diff) >= DRIFT_SNAP_THRESHOLD_MS) {
      this.basePositionMs = position;
      this.baseReceivedAtMs = receivedAtMs;
      this.driftOffset = 0;
      this.driftDuration = 0;
      this.driftStartTime = 0;
      this.lastReturnedPosMs = position;
      this.hasReturnedPos = true;
      return true;
    }

    // 正向小漂移仅立即吸收 15%；负向小漂移（轮询滞后）不做立即回拉，靠后续平滑吸收避免倒退抖动
    const immediate = diff > 0 ? diff * IMMEDIATE_DRIFT_RATIO : 0;
    this.basePositionMs = currentEst + immediate;
    this.baseReceivedAtMs = receivedAtMs;
    this.driftOffset = diff - immediate;
    this.driftStartTime = receivedAtMs;
    this.driftDuration = DRIFT_ABSORPTION_DURATION_MS;
    return false;
  }

  now(frameNowMs: number): number {
    if (!this.isPlaying) {
      return this.basePositionMs;
    }

    const elapsed = Math.max(0, frameNowMs - this.baseReceivedAtMs);
    let pos = this.basePositionMs + elapsed * this.playbackRate;

    if (this.driftDuration > 0) {
      const progress = Math.min(
        1,
        Math.max(0, (frameNowMs - this.driftStartTime) / this.driftDuration),
      );
      pos += this.driftOffset * progress;
      if (progress >= 1) {
        this.driftDuration = 0;
        this.driftOffset = 0;
      }
    }

    if (this.hasReturnedPos) {
      pos = Math.max(this.lastReturnedPosMs, pos);
    }
    this.lastReturnedPosMs = pos;
    this.hasReturnedPos = true;
    return pos;
  }

  getPlaybackRate(): number {
    return this.playbackRate;
  }
}

export function createPlaybackClock(): PlaybackClock {
  return new DesktopLyricPlaybackClock();
}
