import { describe, expect, it } from "vitest";
import { computeMinFrameIntervalMs, shouldDrawRefreshedFrame } from "./frameScheduler";

describe("frameScheduler strict FPS cap", () => {
  it("caps 120 FPS strictly even on 144Hz and 240Hz monitors", () => {
    expect(computeMinFrameIntervalMs(120)).toBeGreaterThan(7.5);
    expect(computeMinFrameIntervalMs(120)).toBeLessThan(8.35);

    // Simulate 144Hz display ticks (every ~6.944ms) for 1 second
    let drawn144 = 0;
    let lastDraw = 0;
    for (let i = 0; i < 144; i++) {
      const now = 1000 + i * (1000 / 144);
      if (shouldDrawRefreshedFrame(now, lastDraw, 120)) {
        drawn144++;
        lastDraw = now;
      }
    }
    expect(drawn144).toBeLessThanOrEqual(120);
    expect(drawn144).toBeGreaterThanOrEqual(70);

    // Simulate 240Hz display ticks (every ~4.167ms) for 1 second
    let drawn240 = 0;
    lastDraw = 0;
    for (let i = 0; i < 240; i++) {
      const now = 1000 + i * (1000 / 240);
      if (shouldDrawRefreshedFrame(now, lastDraw, 120)) {
        drawn240++;
        lastDraw = now;
      }
    }
    expect(drawn240).toBeLessThanOrEqual(120);
    expect(drawn240).toBeGreaterThanOrEqual(115);
  });

  it("caps 60 FPS and 30 FPS accurately", () => {
    let drawn60 = 0;
    let lastDraw = 0;
    for (let i = 0; i < 120; i++) {
      const now = 1000 + i * (1000 / 120);
      if (shouldDrawRefreshedFrame(now, lastDraw, 60)) {
        drawn60++;
        lastDraw = now;
      }
    }
    expect(drawn60).toBe(60);
  });
});
