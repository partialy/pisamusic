import { describe, expect, it } from "vitest";
import { MainPlayerParticleEngine } from "./mainPlayerParticleEngine";

function createRng(seed = 99): () => number {
  let s = seed;
  return () => {
    s = (s * 1664525 + 1013904223) >>> 0;
    return s / 0x100000000;
  };
}

describe("MainPlayerParticleEngine", () => {
  it("populates and scales particle pools per weather effect and density", () => {
    const engine = new MainPlayerParticleEngine(createRng(1));
    engine.configure("snow", 100);
    expect(engine.particleCount).toBe(145);

    engine.configure("rain", 50);
    expect(engine.particleCount).toBe(95);

    engine.configure("bubbles", 100);
    expect(engine.particleCount).toBe(78);

    engine.configure("stardust", 100);
    expect(engine.particleCount).toBe(110);

    engine.configure("none", 100);
    expect(engine.particleCount).toBe(0);
  });

  it("spawns themed ripples and shards and ages them cleanly to completion", () => {
    const engine = new MainPlayerParticleEngine(createRng(5));
    engine.configure("snow", 85);
    engine.spawnRipple(400, 300, "winter", "#9dd4ff", false);
    expect(engine.activeRippleCount).toBe(1);
    expect(engine.activeShardCount).toBe(16);

    for (let i = 0; i < 60; i++) {
      engine.step(0.05, i * 0.05, true, 1, true, 1280, 720);
    }
    expect(engine.activeRippleCount).toBe(0);
    expect(engine.activeShardCount).toBe(0);
  });

  it("supports bubble pointer interaction and stays stable when paused", () => {
    const engine = new MainPlayerParticleEngine(createRng(11));
    engine.configure("bubbles", 80);
    engine.setPointer(500, 300, 1280);
    engine.step(0.016, 0.5, true, 1, true, 1280, 720);
    engine.step(0.016, 0.5, false, 1, true, 1280, 720);
    engine.clearPointer();
    expect(engine.particleCount).toBeGreaterThan(40);
  });
});
