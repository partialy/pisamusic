import { describe, expect, it } from "vitest";
import {
  MIN_CROP_FRACTION,
  adjustCropRect,
  clampCropRect,
  fullCropRect,
  isFullCropRect,
  toPixelCropBounds,
} from "./imageEditorMath";

describe("imageEditorMath", () => {
  it("clampCropRect enforces min fraction and unit bounds", () => {
    const clamped = clampCropRect({ left: -0.2, top: 0.95, right: 0.05, bottom: 1.5 });
    expect(clamped.left).toBeCloseTo(0, 4);
    expect(clamped.top).toBeCloseTo(1 - MIN_CROP_FRACTION, 4);
    expect(clamped.right).toBeCloseTo(MIN_CROP_FRACTION, 4);
    expect(clamped.bottom).toBeCloseTo(1, 4);
  });

  it("adjustCropRect moves box without changing size or leaving bounds", () => {
    const start = { left: 0.2, top: 0.3, right: 0.6, bottom: 0.7 };
    const moved = adjustCropRect(start, "move", 0.8, -0.5);
    expect(moved.left).toBeCloseTo(0.6, 4);
    expect(moved.right).toBeCloseTo(1.0, 4);
    expect(moved.top).toBeCloseTo(0.0, 4);
    expect(moved.bottom).toBeCloseTo(0.4, 4);
    expect(isFullCropRect(moved)).toBe(false);
  });

  it("adjustCropRect never inverts corner handles", () => {
    const start = { left: 0.2, top: 0.2, right: 0.8, bottom: 0.8 };
    const dragged = adjustCropRect(start, "top-left", 0.9, 0.9);
    expect(dragged.right - dragged.left).toBeGreaterThanOrEqual(MIN_CROP_FRACTION - 0.0001);
    expect(dragged.bottom - dragged.top).toBeGreaterThanOrEqual(MIN_CROP_FRACTION - 0.0001);
  });

  it("toPixelCropBounds maps normalized rect to valid pixel bounds", () => {
    const bounds = toPixelCropBounds({ left: 0.25, top: 0.5, right: 0.75, bottom: 1.0 }, 1000, 800);
    expect(bounds).toEqual({ x: 250, y: 400, width: 500, height: 400 });
    expect(isFullCropRect(fullCropRect())).toBe(true);
  });
});
