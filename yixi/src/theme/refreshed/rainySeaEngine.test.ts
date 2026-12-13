import { describe, expect, it } from "vitest";
import { RainySeaEngine } from "./rainySeaEngine";

function createRng(seed = 42): () => number {
  let s = seed;
  return () => {
    s = (s * 1664525 + 1013904223) >>> 0;
    return s / 0x100000000;
  };
}

describe("RainySeaEngine", () => {
  it("scales raindrop pools by density and clamps dt safely", () => {
    const engine = new RainySeaEngine(createRng(7));
    engine.resize(1280, 720, 100);
    expect(engine.dropCounts.far).toBe(195);
    expect(engine.dropCounts.mid).toBe(155);
    expect(engine.dropCounts.near).toBe(38);

    engine.step(
      0.5, // rawDt > 0.05 should be clamped
      true,
      1.0,
      50,
      {
        lightningEnabled: true,
        windEnabled: true,
        windAngleDeg: 10,
        dropScale: 1.0,
        foregroundRain: true,
      },
      1280,
      720
    );
    expect(engine.dropCounts.far).toBe(98);
    expect(engine.dropCounts.mid).toBe(78);
    expect(engine.dropCounts.near).toBe(19);
  });

  it("follows double-flash lightning curve and decays cleanly to zero", () => {
    const engine = new RainySeaEngine(createRng(13));
    engine.resize(1280, 720, 85);
    let woken = 0;
    const unsub = engine.onWake(() => {
      woken++;
    });

    engine.triggerLightning();
    expect(woken).toBe(1);
    expect(engine.isLightningActive).toBe(true);

    const opts = {
      lightningEnabled: true,
      windEnabled: true,
      windAngleDeg: 10,
      dropScale: 1.0,
      foregroundRain: true,
    };

    // Main peak (~40ms)
    engine.step(0.039, true, 1.0, 85, opts, 1280, 720);
    const mainPeak = engine.flashIntensity;
    expect(mainPeak).toBeGreaterThan(0.9);

    // Dip (~120ms)
    engine.step(0.05, true, 1.0, 85, opts, 1280, 720);
    engine.step(0.035, true, 1.0, 85, opts, 1280, 720);
    const dip = engine.flashIntensity;
    expect(dip).toBeLessThan(mainPeak);

    // Secondary flash (~175ms)
    engine.step(0.05, true, 1.0, 85, opts, 1280, 720);
    const secondPeak = engine.flashIntensity;
    expect(secondPeak).toBeGreaterThan(dip);

    // Full decay after 1.3s
    for (let i = 0; i < 30; i++) {
      engine.step(0.05, true, 1.0, 85, opts, 1280, 720);
    }
    expect(engine.flashIntensity).toBe(0);
    expect(engine.isLightningActive).toBe(false);
    unsub();
  });

  it("smoothly drives wind angle to zero when wind is disabled", () => {
    const engine = new RainySeaEngine(createRng(21));
    engine.resize(1280, 720, 85);
    const opts = {
      lightningEnabled: false,
      windEnabled: false,
      windAngleDeg: 25,
      dropScale: 1.5,
      foregroundRain: false,
    };
    for (let i = 0; i < 40; i++) {
      engine.step(0.05, true, 1.0, 85, opts, 1280, 720);
    }
    expect(Math.abs(engine.sharedState.smoothWindRad)).toBeLessThan(0.005);
    expect(engine.sharedState.smoothDropScale).toBeCloseTo(1.5, 2);
  });
});
