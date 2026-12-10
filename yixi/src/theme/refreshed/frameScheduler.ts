import type { RefreshedTargetFps } from "./types";

export interface RefreshedFrameTick {
  now: number;
  dt: number;
  simTime: number;
  activeMotion: boolean;
}

export type RefreshedFrameListener = (tick: RefreshedFrameTick) => void;

/**
 * 严格帧间隔判定（包含 120 FPS，在 144Hz/240Hz 显示器上严格封顶，不溢出空跑）
 */
export function computeMinFrameIntervalMs(targetFps: RefreshedTargetFps): number {
  const safeFps = Math.max(1, targetFps);
  return (1000 / safeFps) * 0.96;
}

export function shouldDrawRefreshedFrame(
  now: number,
  lastDrawTs: number,
  targetFps: RefreshedTargetFps
): boolean {
  if (lastDrawTs <= 0) return true;
  return now - lastDrawTs >= computeMinFrameIntervalMs(targetFps);
}

/**
 * 焕新主题统一 120FPS 自适应 rAF 调度器：
 * - 单一 rAF 驱动全 App 背景、业务区前景天气、迷你底栏玻璃窗与进度条；
 * - 零订阅者或窗口不可见/主动挂起时完全停止 rAF，零后台空转；
 * - 默认 120 FPS，且在 144Hz/240Hz 显示器上严格按帧间隔封顶，避免超额空跑。
 */
export class RefreshedFrameScheduler {
  private listeners = new Set<RefreshedFrameListener>();
  private rafId: number | null = null;
  private targetFps: RefreshedTargetFps = 120;
  private suspended = false;
  private activeMotion = true;
  private lastFrameTs = 0;
  private lastDrawTs = 0;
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
    this.targetFps = fps;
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
    this.lastDrawTs = 0;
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

    if (!shouldDrawRefreshedFrame(now, this.lastDrawTs, this.targetFps)) {
      return;
    }

    const dt = Math.min(0.06, Math.max(0.001, (now - this.lastFrameTs) / 1000));
    this.lastFrameTs = now;
    this.lastDrawTs = now;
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
