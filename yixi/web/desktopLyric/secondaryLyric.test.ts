import { describe, expect, it } from "vitest";
import type { DesktopLyricLine } from "../../src/types/desktopLyric";
import {
  computeAlignedLineProgress,
  computeDualLineVerticalMetrics,
  getSecondaryCapabilities,
  getSecondaryText,
  resolveEffectiveSecondaryMode,
} from "./secondaryLyric";

const makeLine = (overrides: Partial<DesktopLyricLine> = {}): DesktopLyricLine => ({
  startTimeMs: 1000,
  endTimeMs: 4000,
  text: "hello world",
  words: [],
  ...overrides,
});

describe("desktop secondaryLyric helpers", () => {
  it("resolves effective secondary mode with fallback and preserves explicit off", () => {
    const transOnly = [makeLine({ translatedText: "你好世界" })];
    const romaOnly = [makeLine({ romanText: "he lo we rld" })];
    const both = [makeLine({ translatedText: "你好世界", romanText: "he lo we rld" })];
    const neither = [makeLine()];

    expect(resolveEffectiveSecondaryMode(both, "off")).toBe("off");
    expect(resolveEffectiveSecondaryMode(both, "translation")).toBe("translation");
    expect(resolveEffectiveSecondaryMode(both, "romanization")).toBe("romanization");

    expect(resolveEffectiveSecondaryMode(romaOnly, "translation")).toBe("romanization");
    expect(resolveEffectiveSecondaryMode(transOnly, "romanization")).toBe("translation");
    expect(resolveEffectiveSecondaryMode(neither, "translation")).toBe("off");

    expect(getSecondaryCapabilities(both)).toEqual({
      hasTranslation: true,
      hasRomanization: true,
    });
    expect(getSecondaryText(both, 0, "translation")).toBe("你好世界");
    expect(getSecondaryText(both, 0, "romanization")).toBe("he lo we rld");
    expect(getSecondaryText(both, 0, "off")).toBe("");
  });

  it("computes dual-line vertical metrics keeping subSize 1px smaller and compressing only when constrained", () => {
    const single = computeDualLineVerticalMetrics(120, 32, false);
    expect(single.subBaselineY).toBe(0);
    expect(single.subSize).toBe(0);
    expect(single.mainBaselineY).toBe(Math.round(120 / 2 + 32 * 0.35));

    const dualNormal = computeDualLineVerticalMetrics(140, 32, true);
    expect(dualNormal.subSize).toBe(31);
    expect(dualNormal.subBaselineY).toBeGreaterThan(dualNormal.mainBaselineY + 32);

    const dualTight = computeDualLineVerticalMetrics(100, 48, true);
    expect(dualTight.subSize).toBeLessThan(47);
    expect(dualTight.subSize).toBeGreaterThanOrEqual(10);
  });

  it("computes line and word-level proportional progress accurately", () => {
    const runs = [
      { x: 0, width: 40, startTimeMs: 1000, endTimeMs: 2000 },
      { x: 40, width: 60, startTimeMs: 2000, endTimeMs: 4000 },
    ];

    expect(computeAlignedLineProgress(runs, 1000, 4000, 100, 900, true)).toBe(0);
    expect(computeAlignedLineProgress(runs, 1000, 4000, 100, 1500, true)).toBeCloseTo(0.2, 4);
    expect(computeAlignedLineProgress(runs, 1000, 4000, 100, 3000, true)).toBeCloseTo(0.7, 4);
    expect(computeAlignedLineProgress(runs, 1000, 4000, 100, 4200, true)).toBe(1);

    expect(computeAlignedLineProgress([], 1000, 4000, 0, 2500, false)).toBeCloseTo(0.5, 4);
  });
});
