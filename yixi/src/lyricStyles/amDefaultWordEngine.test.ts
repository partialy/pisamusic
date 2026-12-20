import { describe, expect, it } from "vitest";
import {
  buildEmphasizeKeyframes,
  buildWordMaskKeyframes,
  chunkAndSplitLyricWords,
  generateFadeGradient,
  normalizeMaskTimeline,
  resolveDefaultColorMode,
  shouldEmphasize,
} from "./amDefaultWordEngine";

describe("amDefaultWordEngine", () => {
  it("正确拆分多空格词、合并西文音节并保留 CJK 单字", () => {
    const chunks = chunkAndSplitLyricWords([
      { word: "Su", startTime: 0, endTime: 200 },
      { word: "gar ", startTime: 200, endTime: 500 },
      { word: "you are", startTime: 500, endTime: 1100 },
      { word: "你", startTime: 1100, endTime: 1300 },
      { word: "好", startTime: 1300, endTime: 1500 },
    ]);
    expect(Array.isArray(chunks[0])).toBe(true);
    const firstGroup = chunks[0] as Array<{ word: string }>;
    expect(firstGroup.map((w) => w.word).join("")).toBe("Sugar ");
    expect(chunks.some((c) => !Array.isArray(c) && c.word === "你")).toBe(true);
    expect(chunks.some((c) => !Array.isArray(c) && c.word === "好")).toBe(true);
    expect(chunks.some((c) => !Array.isArray(c) && c.word === "you")).toBe(true);
    expect(chunks.some((c) => !Array.isArray(c) && c.word === "are")).toBe(true);
  });

  it("长词强调条件对齐 AMLL", () => {
    expect(shouldEmphasize({ word: "爱", startTime: 0, endTime: 1200 })).toBe(true);
    expect(shouldEmphasize({ word: "爱", startTime: 0, endTime: 900 })).toBe(false);
    expect(shouldEmphasize({ word: "abcdefgh", startTime: 0, endTime: 2000 })).toBe(false);
    expect(shouldEmphasize({ word: "   ", startTime: 0, endTime: 2000 })).toBe(false);
  });

  it("正确区分同色单层与异色双层模式", () => {
    const same = resolveDefaultColorMode("#ffffff", "#FFFFFF");
    expect(same.dualColor).toBe(false);
    expect(same.unlitAlpha).toBe(0.32);

    const lowAlpha = resolveDefaultColorMode("rgba(255, 255, 255, 0.5)", "#ffffff");
    expect(lowAlpha.dualColor).toBe(false);
    expect(lowAlpha.unlitAlpha).toBe(0.5);

    const dual = resolveDefaultColorMode("#aaaaaa", "#ffcc00");
    expect(dual.dualColor).toBe(true);
    expect(dual.highlightRgb).toEqual({ r: 255, g: 204, b: 0 });
  });

  it("生成合法且单调非降的 maskPosition 关键帧，并兜底异常时间戳", () => {
    const normalized = normalizeMaskTimeline(
      [
        { word: "你", startTime: 500, endTime: 200, width: 40, height: 40, padding: 0 },
        { word: "好", startTime: 400, endTime: 1200, width: 40, height: 40, padding: 0 },
      ],
      100,
      900,
    );
    expect(normalized.totalDurationMs).toBe(1100);
    expect(normalized.words[0].endTime).toBeGreaterThanOrEqual(normalized.words[0].startTime);

    const frames = buildWordMaskKeyframes(
      normalized.words,
      normalized.startMs,
      normalized.totalDurationMs,
      0,
      20,
    );
    expect(frames[0].offset).toBe(0);
    expect(frames[frames.length - 1].offset).toBe(1);
    for (let i = 1; i < frames.length; i++) {
      expect(frames[i].offset).toBeGreaterThanOrEqual(frames[i - 1].offset);
    }
  });

  it("渐变遮罩与强调关键帧格式有效", () => {
    const [gradient, aspect] = generateFadeGradient(0.5, "rgba(0,0,0,1)", "rgba(0,0,0,0.32)");
    expect(gradient).toContain("linear-gradient");
    expect(aspect).toBeCloseTo(2.5, 4);

    const floatOnly = buildEmphasizeKeyframes(1100, { r: 255, g: 255, b: 255 });
    expect(floatOnly.floatOnly).toBe(true);
    expect(floatOnly.frames).toHaveLength(32);

    const glow = buildEmphasizeKeyframes(2500, { r: 255, g: 200, b: 100 });
    expect(glow.floatOnly).toBe(false);
    expect(String(glow.frames[10].transform)).toContain("matrix3d");
    expect(String(glow.frames[10].textShadow)).toContain("rgba(255,200,100,");
  });
});
