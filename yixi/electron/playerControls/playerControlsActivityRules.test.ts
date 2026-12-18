import { describe, expect, it } from "vitest";
import {
  createPlayerControlsActivityState,
  isPointInsideWindow,
  reducePlayerControlsActivity,
} from "./playerControlsActivityRules";

const bounds = { x: 100, y: 50, width: 1200, height: 800 };

describe("player controls pointer activity rules", () => {
  it("treats the left and top edges as inside", () => {
    expect(isPointInsideWindow({ x: 100, y: 50 }, bounds)).toBe(true);
  });

  it("uses right and bottom edges as exclusive bounds", () => {
    expect(isPointInsideWindow({ x: 1300, y: 100 }, bounds)).toBe(false);
    expect(isPointInsideWindow({ x: 200, y: 850 }, bounds)).toBe(false);
  });

  it("hides immediately after the pointer leaves the window", () => {
    const active = createPlayerControlsActivityState({ x: 300, y: 80 }, 1000);
    const next = reducePlayerControlsActivity(active, {
      point: { x: 99, y: 80 },
      bounds,
      nowMs: 1100,
      windowAvailable: true,
    });
    expect(next.event).toMatchObject({
      visible: false,
      pointerInside: false,
      reason: "pointer-left-window",
    });
  });

  it("stays visible while the pointer moves in the top control area", () => {
    const active = createPlayerControlsActivityState({ x: 300, y: 50 }, 1000);
    const next = reducePlayerControlsActivity(active, {
      point: { x: 301, y: 50 },
      bounds,
      nowMs: 3900,
      windowAvailable: true,
    });
    expect(next.state.visible).toBe(true);
    expect(next.state.lastActivityAtMs).toBe(3900);
  });

  it("hides after exactly 3000ms without movement", () => {
    const active = createPlayerControlsActivityState({ x: 300, y: 80 }, 1000);
    const next = reducePlayerControlsActivity(active, {
      point: { x: 300, y: 80 },
      bounds,
      nowMs: 4000,
      windowAvailable: true,
    });
    expect(next.event?.reason).toBe("pointer-idle");
    expect(next.state.visible).toBe(false);
  });

  it("shows again when the pointer moves after an idle hide", () => {
    const hidden = {
      ...createPlayerControlsActivityState({ x: 300, y: 80 }, 1000),
      visible: false,
    };
    const next = reducePlayerControlsActivity(hidden, {
      point: { x: 301, y: 80 },
      bounds,
      nowMs: 5000,
      windowAvailable: true,
    });
    expect(next.event?.reason).toBe("pointer-moved");
    expect(next.state.visible).toBe(true);
  });
});
