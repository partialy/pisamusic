import { describe, expect, it } from "vitest";
import { FramePacer } from "./frameScheduler";

function simulateDisplay(displayHz: number, targetFps: number, durationSec = 2, jitterMs = 0): number {
  const pacer = new FramePacer(targetFps);
  const totalTicks = Math.round(displayHz * durationSec);
  const stepMs = 1000 / displayHz;
  let drawn = 0;
  for (let i = 0; i < totalTicks; i++) {
    const jitter = jitterMs > 0 ? ((i % 3) - 1) * jitterMs : 0;
    const now = 1000 + i * stepMs + jitter;
    if (pacer.shouldDraw(now)) {
      drawn++;
    }
  }
  return drawn / durationSec;
}

describe("FramePacer phase-accurate FPS cap", () => {
  it("runs ~120 FPS on 144Hz monitors without halving to 72 FPS or overflowing to 144 FPS", () => {
    const fps144 = simulateDisplay(144, 120, 3);
    expect(fps144).toBeGreaterThanOrEqual(118);
    expect(fps144).toBeLessThanOrEqual(121);
  });

  it("caps 240Hz monitors strictly at 120 FPS", () => {
    const fps240 = simulateDisplay(240, 120, 2);
    expect(fps240).toBeGreaterThanOrEqual(119);
    expect(fps240).toBeLessThanOrEqual(121);
  });

  it("delivers steady 30 FPS backdrop pacing even on 144Hz displays", () => {
    const fps30On144 = simulateDisplay(144, 30, 3);
    expect(fps30On144).toBeGreaterThanOrEqual(29);
    expect(fps30On144).toBeLessThanOrEqual(31);
  });

  it("stays rock-solid at native 120Hz and 60Hz with typical vsync jitter", () => {
    expect(simulateDisplay(120, 120, 2, 0.3)).toBeGreaterThanOrEqual(119);
    expect(simulateDisplay(60, 60, 2, 0.3)).toBeGreaterThanOrEqual(59.5);
  });

  it("does not burst catch-up frames after a long pause/stall", () => {
    const pacer = new FramePacer(60);
    expect(pacer.shouldDraw(1000)).toBe(true);
    // Simulate 500ms stall
    expect(pacer.shouldDraw(1500)).toBe(true);
    // Immediately following frame 6ms later must be skipped (no burst)
    expect(pacer.shouldDraw(1506)).toBe(false);
  });
});
