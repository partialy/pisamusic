import { describe, expect, it } from "vitest";
import { computeSmoothShimmerX } from "./barProgressRenderer";

describe("computeSmoothShimmerX", () => {
  it("moves monotonically forward within each cycle even when activeLen grows discretely at large simTime", () => {
    const rate = 0.36;
    const period = 1 / rate;
    // Simulate a song that has been playing for 180 seconds (where dynamic modulo used to violently jump backwards)
    const cycleStart = Math.ceil(180 / period) * period + 0.05;
    let prev = computeSmoothShimmerX(cycleStart, 320, rate, 28);

    for (let step = 1; step <= 120; step++) {
      const t = cycleStart + step * 0.016;
      if ((t * rate) % 1 < ((cycleStart + (step - 1) * 0.016) * rate) % 1) {
        break; // Stop right before natural cycle wrap
      }
      // Simulate discrete audio timeupdate ticks growing tx every 15 frames
      const activeLen = 320 + Math.floor(step / 15) * 4;
      const cur = computeSmoothShimmerX(t, activeLen, rate, 28);
      expect(cur).toBeGreaterThan(prev);
      prev = cur;
    }
  });

  it("wraps cleanly back to -margin at cycle boundary and stays bounded for tiny activeLen", () => {
    const start = computeSmoothShimmerX(0, 10, 0.5, 26);
    expect(start).toBe(-26);
    const mid = computeSmoothShimmerX(1.0, 10, 0.5, 26);
    expect(mid).toBeCloseTo(60, 5);
    const wrapped = computeSmoothShimmerX(2.0, 10, 0.5, 26);
    expect(wrapped).toBeCloseTo(-26, 5);
  });
});
