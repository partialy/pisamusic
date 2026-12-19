import { describe, expect, it } from "vitest";
import { resolveRestoredBounds, type DisplayInfo } from "./desktopLyricBounds";

describe("desktopLyricBounds", () => {
  const displays: DisplayInfo[] = [
    {
      bounds: { x: 0, y: 0, width: 1920, height: 1080 },
      workArea: { x: 0, y: 0, width: 1920, height: 1040 },
      isPrimary: true,
    },
    {
      bounds: { x: -2560, y: 0, width: 2560, height: 1440 },
      workArea: { x: -2560, y: 0, width: 2560, height: 1400 },
      isPrimary: false,
    },
  ];

  it("restores coordinates on negative left secondary display correctly", () => {
    const res = resolveRestoredBounds(
      { x: -2000, y: 100, width: 800, height: 120 },
      displays,
      false,
    );
    expect(res.x).toBe(-2000);
    expect(res.y).toBe(100);
    expect(res.width).toBe(800);
    expect(res.height).toBe(120);
  });

  it("falls back safely when coordinates are completely out of all displays", () => {
    const res = resolveRestoredBounds(
      { x: 9000, y: 9000, width: 800, height: 120 },
      displays,
      false,
    );
    expect(res.x).toBeGreaterThanOrEqual(0);
    expect(res.x).toBeLessThanOrEqual(1920 - 800);
    expect(res.y).toBeGreaterThanOrEqual(0);
    expect(res.y).toBeLessThanOrEqual(1040 - 120);
  });

  it("preserves legitimate x=0 and y=0", () => {
    const res = resolveRestoredBounds(
      { x: 0, y: 0, width: 800, height: 120 },
      displays,
      false,
    );
    expect(res.x).toBe(0);
    expect(res.y).toBe(0);
  });

  it("centers on display when x or y is null", () => {
    const res = resolveRestoredBounds(
      { x: null, y: null, width: 800, height: 120 },
      displays,
      false,
    );
    expect(res.x).toBe(Math.round((1920 - 800) / 2));
    expect(res.y).toBe(1040 - 120 - 80);
  });

  it("respects overlayTaskbar using bounds instead of workArea", () => {
    const withOverlay = resolveRestoredBounds(
      { x: null, y: null, width: 800, height: 120 },
      displays,
      true,
    );
    expect(withOverlay.y).toBe(1080 - 120 - 80);
  });
});
