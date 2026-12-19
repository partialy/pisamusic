import { describe, expect, it } from "vitest";
import { computeStaticIdleWakeDelayMs, FrameRateLimiter } from "./frameScheduler";
import { LyricCanvasRenderer, type LyricRenderRuntime } from "./LyricCanvasRenderer";

class CountingRuntime implements LyricRenderRuntime {
  currentTime = 1000;
  private nextId = 1;
  private frames = new Map<number, FrameRequestCallback>();
  private timers = new Map<number, { fireAt: number; cb: () => void }>();

  now(): number {
    return this.currentTime;
  }

  requestFrame(cb: FrameRequestCallback): number {
    const id = this.nextId++;
    this.frames.set(id, cb);
    return id;
  }

  cancelFrame(id: number): void {
    this.frames.delete(id);
  }

  scheduleTimeout(cb: () => void, ms: number): ReturnType<typeof setTimeout> {
    const id = this.nextId++;
    this.timers.set(id, { fireAt: this.currentTime + ms, cb });
    return id as unknown as ReturnType<typeof setTimeout>;
  }

  clearTimeout(id: ReturnType<typeof setTimeout>): void {
    this.timers.delete(id as unknown as number);
  }

  pendingFrames(): number {
    return this.frames.size;
  }

  pendingTimers(): number {
    return this.timers.size;
  }

  stepFrame(advanceMs: number): void {
    this.currentTime += advanceMs;
    const dueTimers = Array.from(this.timers.entries()).filter(
      ([, entry]) => entry.fireAt <= this.currentTime,
    );
    for (const [id, entry] of dueTimers) {
      this.timers.delete(id);
      entry.cb();
    }
    const entries = Array.from(this.frames.entries());
    this.frames.clear();
    for (const [, cb] of entries) {
      cb(this.currentTime);
    }
  }
}

function createCountingCanvas() {
  let clearCount = 0;
  const canvas = {
    width: 800,
    height: 120,
    style: { width: "800px", height: "120px" },
    getContext: () => ({
      font: "",
      fillStyle: "",
      strokeStyle: "",
      lineWidth: 1,
      lineJoin: "",
      miterLimit: 1,
      globalAlpha: 1,
      textBaseline: "",
      textAlign: "",
      shadowColor: "",
      shadowBlur: 0,
      shadowOffsetX: 0,
      shadowOffsetY: 0,
      clearRect: () => {
        clearCount += 1;
      },
      beginPath: () => {},
      rect: () => {},
      clip: () => {},
      strokeText: () => {},
      fillText: () => {},
      measureText: (text: string) => ({ width: text.length * 10 }),
      save: () => {},
      restore: () => {},
      translate: () => {},
      scale: () => {},
      setTransform: () => {},
    }),
  } as unknown as HTMLCanvasElement;
  return { canvas, getClearCount: () => clearCount };
}

describe("frameScheduler", () => {
  it("caps 144Hz ticks to at most 60FPS while preserving 60Hz ticks", () => {
    const highRefreshLimiter = new FrameRateLimiter(60);
    let drawnHigh = 0;
    for (let i = 0; i < 144; i += 1) {
      if (highRefreshLimiter.shouldDraw(i * (1000 / 144))) {
        drawnHigh += 1;
      }
    }
    expect(drawnHigh).toBeLessThanOrEqual(61);
    expect(drawnHigh).toBeGreaterThanOrEqual(58);

    const standardLimiter = new FrameRateLimiter(60);
    let drawn60 = 0;
    for (let i = 0; i < 60; i += 1) {
      if (standardLimiter.shouldDraw(i * (1000 / 60))) {
        drawn60 += 1;
      }
    }
    expect(drawn60).toBe(60);
  });

  it("computes static idle wake delays accurately across playback phases", () => {
    // 无歌词静止
    expect(
      computeStaticIdleWakeDelayMs({
        isPlaying: true,
        hasLines: false,
        inLineTransition: false,
        cameraSettled: true,
        currentPosMs: 500,
        activeStartMs: 0,
        activeEndMs: 0,
        nextLineStartMs: null,
      }),
    ).toBe(0);

    // 处于有效扫字区间：继续 60FPS
    expect(
      computeStaticIdleWakeDelayMs({
        isPlaying: true,
        hasLines: true,
        inLineTransition: false,
        cameraSettled: true,
        currentPosMs: 1500,
        activeStartMs: 1000,
        activeEndMs: 3000,
        nextLineStartMs: 5000,
      }),
    ).toBeNull();

    // 处于句间空白期：休眠等待下一句开始
    expect(
      computeStaticIdleWakeDelayMs({
        isPlaying: true,
        hasLines: true,
        inLineTransition: false,
        cameraSettled: true,
        currentPosMs: 3100,
        activeStartMs: 1000,
        activeEndMs: 3000,
        nextLineStartMs: 5000,
      }),
    ).toBe(1500);
  });

  it("throttles LyricCanvasRenderer to <= 60FPS and sleeps when lines are empty or idle", () => {
    const runtime = new CountingRuntime();
    const { canvas, getClearCount } = createCountingCanvas();
    const live = { textContent: "" } as HTMLElement;
    const renderer = new LyricCanvasRenderer(canvas, live, runtime);

    // 无歌词播放时绘制一次空状态后即停止 rAF 空转
    renderer.syncClock({ positionMs: 0, isPlaying: true, discontinuity: true });
    expect(runtime.pendingFrames()).toBe(1);
    runtime.stepFrame(7);
    expect(runtime.pendingFrames()).toBe(0);

    // 传入前奏 + 歌词后立即唤醒，在 144Hz 模拟下不超过 60FPS 绘制次数
    renderer.setLyric({
      kind: "line",
      lines: [
        { text: "第一句", startTimeMs: 0, endTimeMs: 1000, words: [] },
        { text: "第二句", startTimeMs: 4000, endTimeMs: 6000, words: [] },
      ],
    });
    renderer.syncClock({ positionMs: 100, isPlaying: true, discontinuity: true });

    const before = getClearCount();
    for (let i = 0; i < 72; i += 1) {
      runtime.stepFrame(1000 / 144);
    }
    const drawsInHalfSecond = getClearCount() - before;
    expect(drawsInHalfSecond).toBeLessThanOrEqual(32);

    // 推进到 1000~4000ms 的句间留白，rAF 停表转为低频 wakeTimer
    for (let i = 0; i < 120; i += 1) {
      runtime.stepFrame(1000 / 144);
    }
    expect(runtime.pendingFrames()).toBe(0);
    expect(runtime.pendingTimers()).toBe(1);

    renderer.dispose();
    expect(runtime.pendingFrames()).toBe(0);
    expect(runtime.pendingTimers()).toBe(0);
  });
});
