import { describe, expect, it } from "vitest";
import { createPlaybackClock } from "./playbackClock";

describe("PlaybackClock", () => {
  it("advances with frame time on initial sync", () => {
    const clock = createPlaybackClock();
    clock.sync({ positionMs: 10_000, isPlaying: true, discontinuity: true }, 1000);
    expect(clock.now(1250)).toBe(10_250);
  });

  it("smoothly absorbs small drift (< 120ms)", () => {
    const clock = createPlaybackClock();
    clock.sync({ positionMs: 10_000, isPlaying: true, discontinuity: true }, 1000);
    expect(clock.now(1250)).toBe(10_250);

    // Sync with +30ms drift
    clock.sync({ positionMs: 10_280, isPlaying: true, discontinuity: false }, 1250);
    const nowAfterSync = clock.now(1250);
    expect(nowAfterSync).toBeGreaterThan(10_250);
    expect(nowAfterSync).toBeLessThan(10_280);

    // After drift duration (180ms later at 1430ms)
    expect(clock.now(1430)).toBe(10_280 + 180);
  });

  it("snaps immediately on discontinuity or large drift", () => {
    const clock = createPlaybackClock();
    clock.sync({ positionMs: 10_000, isPlaying: true, discontinuity: true }, 1000);
    expect(clock.now(1250)).toBe(10_250);

    // Seek / discontinuity
    clock.sync({ positionMs: 60_000, isPlaying: true, discontinuity: true }, 1300);
    expect(clock.now(1300)).toBe(60_000);

    // Large drift (> 120ms) without discontinuity flag
    clock.sync({ positionMs: 65_000, isPlaying: true, discontinuity: false }, 1500);
    expect(clock.now(1500)).toBe(65_000);
  });

  it("does not advance when paused", () => {
    const clock = createPlaybackClock();
    clock.sync({ positionMs: 5_000, isPlaying: false, discontinuity: false }, 1000);
    expect(clock.now(1200)).toBe(5_000);
    expect(clock.now(2000)).toBe(5_000);
  });
});
