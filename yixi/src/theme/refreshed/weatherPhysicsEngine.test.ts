import { describe, expect, it } from "vitest";
import { RefreshedWeatherPhysicsEngine, WEATHER_FIELD_BINS } from "./weatherPhysicsEngine";

function createDeterministicRng(seed = 42): () => number {
  let s = seed;
  return () => {
    s = (s * 1664525 + 1013904223) >>> 0;
    return s / 0x100000000;
  };
}

describe("RefreshedWeatherPhysicsEngine", () => {
  it("accumulates snow on progress bar and extends frost depth downward over time", () => {
    const engine = new RefreshedWeatherPhysicsEngine(createDeterministicRng(1));
    engine.configure("snow", 100);
    engine.resetSnowAndFrost(0);
    expect(engine.averageSnowProgress).toBe(0);

    // Deposit concentrated snow near the middle
    for (let i = 0; i < 20; i++) {
      engine.depositSnowFlake(0.5, 0.9);
    }
    const midBin = Math.floor(0.5 * WEATHER_FIELD_BINS);
    expect(engine.snowDrift[midBin]).toBeGreaterThan(5);
    expect(engine.frostDepth[midBin]).toBe(0);

    // Step simulation to let freeze propagate downward from snow layer
    for (let f = 0; f < 120; f++) {
      engine.step(0.05, f * 0.05, true, false);
    }
    expect(engine.frostDepth[midBin]).toBeGreaterThan(10);

    // Brushing snow reduces local snow height and emits snow puffs
    const beforeBrush = engine.snowDrift[midBin];
    engine.brushSnowAt(0.5);
    expect(engine.snowDrift[midBin]).toBeLessThan(beforeBrush);
    expect(engine.snowPuffs.length).toBeGreaterThan(0);

    // Resetting clears both snow and frost
    engine.resetSnowAndFrost(0);
    expect(engine.snowDrift[midBin]).toBe(0);
    expect(engine.frostDepth[midBin]).toBe(0);
  });

  it("accumulates rain impacts on sill into hanging beads that detach into glass seepage rivulets", () => {
    const engine = new RefreshedWeatherPhysicsEngine(createDeterministicRng(7));
    engine.configure("rain", 100);
    engine.clearRainGlass();
    expect(engine.activeRivuletCount).toBe(0);
    expect(engine.hangingBeadCount).toBe(0);

    // Repeatedly hit the same area on the progress bar top edge
    for (let i = 0; i < 4; i++) {
      engine.depositRainImpact(0.4, 0.9);
    }
    expect(engine.sillSplashes.length).toBeGreaterThan(0);
    expect(engine.hangingBeadCount).toBeGreaterThan(0);

    // Step time until the hanging bead swells past maxR and detaches downward onto the glass
    for (let f = 0; f < 100; f++) {
      engine.step(0.05, f * 0.05, true, false);
    }
    expect(engine.activeRivuletCount).toBeGreaterThan(0);

    engine.clearRainGlass();
    expect(engine.activeRivuletCount).toBe(0);
    expect(engine.hangingBeadCount).toBe(0);
  });

  it("freezes physics when activeMotion is false", () => {
    const engine = new RefreshedWeatherPhysicsEngine(createDeterministicRng(13));
    engine.configure("snow", 85);
    engine.resetSnowAndFrost(0.5);
    const snapshot = engine.snowDrift[50];
    engine.step(0.05, 1.0, false, true);
    expect(engine.snowDrift[50]).toBe(snapshot);
  });
});
