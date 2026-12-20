import { describe, expect, it } from "vitest";
import {
  computeGlassLightAngleDeg,
  computeLiquidLensSlope,
  sdRoundedBox,
} from "./liquidGlassLens";

describe("liquidGlassLens", () => {
  it("computes signed distance accurately for circles and rounded rectangles", () => {
    expect(sdRoundedBox(0, 0, 50, 50, 50)).toBeCloseTo(-50, 4);
    expect(sdRoundedBox(50, 0, 50, 50, 50)).toBeCloseTo(0, 4);
    expect(sdRoundedBox(60, 0, 50, 50, 50)).toBeCloseTo(10, 4);

    expect(sdRoundedBox(0, 0, 100, 40, 16)).toBeCloseTo(-40, 4);
    expect(sdRoundedBox(100, 0, 100, 40, 16)).toBeCloseTo(0, 4);
    expect(sdRoundedBox(100, 50, 100, 40, 16)).toBeGreaterThan(0);
  });

  it("concentrates inverse-power refraction slope near the rim and clears the center", () => {
    expect(computeLiquidLensSlope(0, 24)).toBe(0);
    expect(computeLiquidLensSlope(5, 24)).toBe(0);
    expect(computeLiquidLensSlope(-0.01, 24)).toBeGreaterThan(0.95);
    expect(computeLiquidLensSlope(-12, 24)).toBeLessThan(0.25);
    expect(computeLiquidLensSlope(-24, 24)).toBeCloseTo(0, 4);
    expect(computeLiquidLensSlope(-40, 24)).toBeCloseTo(0, 4);
  });

  it("computes dynamic specular light angle across four cardinal directions", () => {
    const rect = { left: 100, top: 100, width: 100, height: 100 };
    expect(computeGlassLightAngleDeg(150, 100, rect)).toBeCloseTo(0, 1);
    expect(computeGlassLightAngleDeg(200, 150, rect)).toBeCloseTo(90, 1);
    expect(computeGlassLightAngleDeg(150, 200, rect)).toBeCloseTo(180, 1);
    expect(computeGlassLightAngleDeg(100, 150, rect)).toBeCloseTo(270, 1);
  });
});
