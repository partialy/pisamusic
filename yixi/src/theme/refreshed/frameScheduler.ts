import type { RefreshedTargetFps } from "./types";

export interface RefreshedFrameTick {
  now: number;
  dt: number;
  simTime: number;
  activeMotion: boolean;
}

export type RefreshedFrameListener = (tick: RefreshedFrameTick) => void;

/**
 * 基于相位累加器（Bresenham 节拍推进）的精准帧率控制器：
 * - 彻底解决 144Hz 显示器设 120 FPS 时因硬间隔跳过奇数帧而折半成 72 FPS 的相位混叠问题；
 * - 144Hz 屏目标 120 FPS 时稳定运行在 ~120 FPS（每 6 拍绘 5 帧），目标 30 FPS 时稳定运行在 ~30 FPS；
 * - 240Hz 屏目标 120 FPS 时精确封顶 120 FPS；120Hz/60Hz 屏带微小抖动容差，防止偶发掉帧；
 * - 卡顿或切后台恢复后自动钳位，绝不触发追帧突发。
 */
export class FramePacer {
  private targetFps: number;
  private intervalMs: number;
  private toleranceMs: number;
  private nextDrawTs = 0;

  constructor(targetFps: number) {
    this.targetFps = Math.max(1, targetFps);
    this.intervalMs = 1000 / this.targetFps;
    this.toleranceMs = Math.min(0.55, this.intervalMs * 0.06);
  }

  setTargetFps(targetFps: number): void {
    const safe = Math.max(1, targetFps);
    if (safe === this.targetFps) return;
    this.targetFps = safe;
    this.intervalMs = 1000 / safe;
    this.toleranceMs = Math.min(0.55, this.intervalMs * 0.06);
    this.nextDrawTs = 0;
  }

  reset(): void {
    this.nextDrawTs = 0;
  }

  shouldDraw(now: number): boolean {
    if (this.nextDrawTs <= 0 || now < this.nextDrawTs - this.intervalMs * 4) {
      this.nextDrawTs = now + this.intervalMs;
      return true;
    }

    if (now + this.toleranceMs < this.nextDrawTs) {
      return false;
    }

    // 保留相位余数推进下一帧目标时刻；若落后超过一整帧（如后台切回/长卡顿），钳位到 now + intervalMs 避免追帧突发
    const advanced = this.nextDrawTs + this.intervalMs;
    this.nextDrawTs = now - this.nextDrawTs >= this.intervalMs ? now + this.intervalMs : advanced;
    return true;
  }
}

export function computeMinFrameIntervalMs(targetFps: RefreshedTargetFps): number {
  return 1000 / Math.max(1, targetFps);
}

/**
 * 焕新主题统一 120FPS 自适应 rAF 调度器：
 * - 单一 rAF 驱动全 App 背景、业务区前景天气、迷你底栏玻璃窗与进度条；
 * - 零订阅者或窗口不可见/主动挂起时完全停止 rAF，零后台空转；
 * - 使用 FramePacer 相位累加器，在 144Hz/240Hz 显示器上既严格封顶 120 FPS，又不会折半掉成 72 FPS。
 */
export class RefreshedFrameScheduler {
  private listeners = new Set<RefreshedFrameListener>();
  private rafId: number | null = null;
  private pacer = new FramePacer(120);
  private suspended = false;
  private activeMotion = true;
  private lastFrameTs = 0;
  private simTime = 0;
  private visibilityBound = false;

  private readonly onVisibilityChange = () => {
    if (typeof document === "undefined") return;
    if (document.hidden) {
      this.stopLoop();
    } else {
      this.ensureLoop();
    }
  };

  setTargetFps(fps: RefreshedTargetFps): void {
    this.pacer.setTargetFps(fps);
  }

  setSuspended(suspended: boolean): void {
    if (this.suspended === suspended) return;
    this.suspended = suspended;
    if (suspended) {
      this.stopLoop();
    } else {
      this.ensureLoop();
    }
  }

  setActiveMotion(active: boolean): void {
    this.activeMotion = active;
  }

  subscribe(listener: RefreshedFrameListener): () => void {
    this.listeners.add(listener);
    this.bindVisibility();
    this.ensureLoop();
    return () => {
      this.listeners.delete(listener);
      if (this.listeners.size === 0) {
        this.stopLoop();
        this.unbindVisibility();
      }
    };
  }

  private bindVisibility(): void {
    if (this.visibilityBound || typeof document === "undefined") return;
    document.addEventListener("visibilitychange", this.onVisibilityChange);
    this.visibilityBound = true;
  }

  private unbindVisibility(): void {
    if (!this.visibilityBound || typeof document === "undefined") return;
    document.removeEventListener("visibilitychange", this.onVisibilityChange);
    this.visibilityBound = false;
  }

  private ensureLoop(): void {
    if (this.rafId !== null) return;
    if (this.suspended || this.listeners.size === 0) return;
    if (typeof window === "undefined" || typeof document === "undefined") return;
    if (document.hidden) return;

    this.lastFrameTs = performance.now();
    this.pacer.reset();
    this.rafId = window.requestAnimationFrame(this.loop);
  }

  private stopLoop(): void {
    if (this.rafId !== null && typeof window !== "undefined") {
      window.cancelAnimationFrame(this.rafId);
    }
    this.rafId = null;
  }

  private readonly loop = (now: number): void => {
    this.rafId = null;
    if (this.suspended || this.listeners.size === 0) return;
    if (typeof document !== "undefined" && document.hidden) return;

    this.rafId = window.requestAnimationFrame(this.loop);

    if (!this.pacer.shouldDraw(now)) {
      return;
    }

    const dt = Math.min(0.06, Math.max(0.001, (now - this.lastFrameTs) / 1000));
    this.lastFrameTs = now;
    if (this.activeMotion) {
      this.simTime += dt;
    }

    const payload: RefreshedFrameTick = {
      now,
      dt,
      simTime: this.simTime,
      activeMotion: this.activeMotion,
    };
    for (const listener of this.listeners) {
      listener(payload);
    }
  };
}

export const refreshedFrameScheduler = new RefreshedFrameScheduler();
export const mainPlayerFrameScheduler = new RefreshedFrameScheduler();
