import { describe, expect, it } from "vitest";
import {
  computeCameraTargetX,
  computeLineTransition,
  smoothCamera,
  wordScale,
} from "./lyricAnimation";

describe("lyricAnimation", () => {
  describe("wordScale", () => {
    it("returns 1 when disabled", () => {
      expect(wordScale(0.5, false)).toBe(1);
    });

    it("follows mobile sine curve: 0 -> 1, 0.5 -> 1.14, 1 -> 1", () => {
      expect(wordScale(0, true)).toBeCloseTo(1, 4);
      expect(wordScale(0.5, true)).toBeCloseTo(1.14, 2);
      expect(wordScale(1, true)).toBeCloseTo(1, 4);
    });

    it("clamps input between 0 and 1", () => {
      expect(wordScale(-0.2, true)).toBeCloseTo(1, 4);
      expect(wordScale(1.5, true)).toBeCloseTo(1, 4);
    });
  });

  describe("computeLineTransition", () => {
    it("evaluates start of transition (progress = 0)", () => {
      const state = computeLineTransition(0);
      expect(state.oldLine.y).toBeCloseTo(0, 2);
      expect(state.oldLine.alpha).toBeCloseTo(1, 2);
      expect(state.oldLine.scale).toBeCloseTo(1, 2);

      expect(state.newLine.y).toBeCloseTo(8, 2);
      expect(state.newLine.alpha).toBeCloseTo(0, 2);
      expect(state.newLine.scale).toBeCloseTo(0.94, 2);
    });

    it("evaluates end of transition (progress = 1)", () => {
      const state = computeLineTransition(1);
      expect(state.oldLine.y).toBeCloseTo(-8, 2);
      expect(state.oldLine.alpha).toBeCloseTo(0, 2);
      expect(state.oldLine.scale).toBeCloseTo(0.98, 2);

      expect(state.newLine.y).toBeCloseTo(0, 2);
      expect(state.newLine.alpha).toBeCloseTo(1, 2);
      expect(state.newLine.scale).toBeCloseTo(1, 2);
    });
  });

  describe("computeCameraTargetX & smoothCamera", () => {
    it("centers lines shorter than the viewport", () => {
      const target = computeCameraTargetX(400, 800, 200);
      expect(target).toBe(200); // (800 - 400) / 2
    });

    it("scrolls within valid bounds for long lines", () => {
      // line is 1200, viewport is 800, minTx = -400, maxTx = 0
      // word is at start (x=100) -> idealTx = 400 - 100 = 300 -> clamped to 0
      expect(computeCameraTargetX(1200, 800, 100)).toBe(0);

      // word is at middle (x=600) -> idealTx = 400 - 600 = -200 -> within [-400, 0]
      expect(computeCameraTargetX(1200, 800, 600)).toBe(-200);

      // word is at end (x=1100) -> idealTx = 400 - 1100 = -700 -> clamped to -400
      expect(computeCameraTargetX(1200, 800, 1100)).toBe(-400);
    });

    it("exponentially smooths camera toward target", () => {
      const start = 0;
      const target = 100;
      const next1 = smoothCamera(start, target, 16);
      expect(next1).toBeGreaterThan(0);
      expect(next1).toBeLessThan(target);

      const next2 = smoothCamera(next1, target, 1000);
      expect(next2).toBeCloseTo(target, 1);
    });
  });
});
