import { describe, expect, it } from "vitest";
import { getDefaultDesktopLyricStyleSettings } from "../desktopLyric/desktopLyricDefaults";
import { drawLyricStyleEffect, type EffectStyleId, type LyricStyleEffectFrame } from "./lyricStyleEffects";
import { highlightWeight } from "./lyricEffectDrawing";

function sample(id: EffectStyleId, time: number, wordMode = true, variant: "desktop" | "player" = "desktop") {
  const fills: Array<{ color: string; alpha: number; glow: string; filter: string }> = [];
  const scales: number[] = [];
  const stack: Array<{ alpha: number; color: string; glow: string; filter: string }> = [];
  const context = {
    globalAlpha: 1, fillStyle: "", shadowColor: "", filter: "none",
    save() { stack.push({ alpha: this.globalAlpha, color: this.fillStyle, glow: this.shadowColor, filter: this.filter }); },
    restore() { const state = stack.pop()!; this.globalAlpha = state.alpha; this.fillStyle = state.color; this.shadowColor = state.glow; this.filter = state.filter; },
    fillText() { fills.push({ color: this.fillStyle, alpha: this.globalAlpha, glow: this.shadowColor, filter: this.filter }); },
    translate() {}, scale(x: number) { scales.push(x); }, strokeText() {}, fillRect() {},
  };
  const glyphs = [0, 1].map(index => ({ text: String(index), x: index * 30, y: 40, width: 30,
    logicalX: index * 30, startTimeMs: 1000 + index * 400, endTimeMs: 1400 + index * 400 }));
  const styles = getDefaultDesktopLyricStyleSettings();
  styles.typewriter.showCursor = false;
  styles.spotlight.activeColor = "hsl(200, 90%, 70%)";
  styles.spotlight.glowColor = "rgba(10, 90, 200, 0.3)";
  const frame: LyricStyleEffectFrame = {
    ctx: context as unknown as CanvasRenderingContext2D,
    layout: { glyphs, runs: glyphs, totalWidth: 60, width: 60, height: 60 },
    font: { fontSize: 40, fontFamily: "sans-serif", fontWeight: 600, autoOutline: false, shadowEnabled: false },
    positionMs: time, elapsedMs: time, durationMs: 4000, wordMode, viewportWidth: 400, variant,
  };
  drawLyricStyleEffect(id, styles[id], frame);
  const weights = new Map<string, number>();
  fills.forEach(fill => weights.set(fill.color, (weights.get(fill.color) ?? 0) + fill.alpha));
  return { scales, fills, weights };
}

describe("共享歌词高亮过渡", () => {
  it.each([
    ["desktop", true], ["desktop", false], ["player", true], ["player", false],
  ] as const)("%s 聚光灯在句尾和句间停顿保持已唱文字清晰（逐字：%s）", (variant, wordMode) => {
    const sungColor = getDefaultDesktopLyricStyleSettings().spotlight.sungColor;
    // 包含旧退焦区间、唱词结束时刻，以及下一句尚未开始的长停顿。
    for (const time of [3800, 4000, 5000, 20000]) {
      const frame = sample("spotlight", time, wordMode, variant);
      expect(frame.fills).toHaveLength(2);
      expect(frame.fills.every(fill => fill.filter === "none" && fill.color === sungColor && fill.alpha === 0.9)).toBe(true);
      expect(frame.scales).toEqual([1, 1]);
    }
  });

  it("短字与长字的入场、结束和缓退边界均连续，跳转结果不依赖上一帧", () => {
    for (const duration of [1, 30, 400]) {
      for (const boundary of [1000, 1000 + duration, 1140 + duration]) {
        expect(Math.abs(highlightWeight(boundary - 0.001, 1000, 1000 + duration)
          - highlightWeight(boundary + 0.001, 1000, 1000 + duration))).toBeLessThan(0.0001);
      }
      expect(highlightWeight(1000, 1000, 1000 + duration)).toBe(0);
      expect(highlightWeight(1140 + duration, 1000, 1000 + duration)).toBe(0);
    }
    expect(sample("spotlight", 1450)).toEqual(sample("spotlight", 1450));
  });

  it.each(["spotlight", "bounce", "typewriter"] as const)("%s 字切换时颜色和缩放无突跳", (id) => {
    for (const boundary of [1000, 1400, 1800]) {
      const before = sample(id, boundary - 0.001);
      const after = sample(id, boundary + 0.001);
      for (const color of new Set([...before.weights.keys(), ...after.weights.keys()])) {
        expect(Math.abs((before.weights.get(color) ?? 0) - (after.weights.get(color) ?? 0))).toBeLessThan(0.001);
      }
      before.scales.forEach((scale, index) => expect(Math.abs(scale - after.scales[index])).toBeLessThan(0.001));
    }
  });

  it("逐行聚光的开始和结束平滑衔接，且保留 CSS 颜色与光晕 Alpha", () => {
    const midway = sample("spotlight", 180, false);
    expect(midway.weights.get("hsl(200, 90%, 70%)")).toBeGreaterThan(0);
    expect(midway.fills.some(fill => fill.glow === "rgba(10, 90, 200, 0.3)")).toBe(true);
    for (const boundary of [120, 720, 900]) {
      const before = sample("spotlight", boundary - 0.001, false);
      const after = sample("spotlight", boundary + 0.001, false);
      before.scales.forEach((scale, index) => expect(Math.abs(scale - after.scales[index])).toBeLessThan(0.001));
    }
  });
});
