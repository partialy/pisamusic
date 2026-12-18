import { describe, expect, it } from "vitest";
import type { LyricLine } from "../utils/common/LyricParser";
import { buildWrappedLyricLayout } from "./wrappedLyricLayout";

const context = { measureText: (text: string) => ({ width: /^[\x00-\x7f]+$/.test(text) ? text.length * 10 : 20 }) } as CanvasRenderingContext2D;
const line = (text: string, startTime = 1000, endTime = 2000): LyricLine => ({
  startTime, endTime, words: [{ word: text, startTime, endTime }],
});

describe("播放页长句二维布局", () => {
  it("中文换行后保留全句位置和绝对时序，并在视觉行边界拆分 run", () => {
    const layout = buildWrappedLyricLayout(context, line("你好世界"), { maxWidth: 40, fontSize: 20, centered: false });
    expect(layout.glyphs.map(glyph => glyph.logicalX)).toEqual([0, 20, 40, 60]);
    expect(layout.glyphs.map(glyph => glyph.x)).toEqual([0, 20, 0, 20]);
    expect(layout.glyphs.map(glyph => glyph.startTimeMs)).toEqual([1000, 1250, 1500, 1750]);
    expect(layout.runs.map(run => [run.text, run.logicalX, run.startTimeMs, run.endTimeMs]))
      .toEqual([["你好", 0, 1000, 1500], ["世界", 40, 1500, 2000]]);
    expect(new Set(layout.glyphs.map(glyph => glyph.y)).size).toBe(2);
    expect(layout.totalWidth).toBe(80);
  });

  it("英文优先整词换行，超长单词仍可在窄容器内断开", () => {
    const words = buildWrappedLyricLayout(context, line("one two"), { maxWidth: 45, fontSize: 20, centered: false });
    expect(words.glyphs.slice(4).every(glyph => glyph.y === words.glyphs[4].y)).toBe(true);
    expect(words.glyphs[4].y).toBeGreaterThan(words.glyphs[0].y);
    const long = buildWrappedLyricLayout(context, line("helloworld"), { maxWidth: 30, fontSize: 20, centered: false });
    expect(long.glyphs.every(glyph => glyph.x + glyph.width <= 30)).toBe(true);
    expect(new Set(long.glyphs.map(glyph => glyph.y)).size).toBe(4);
  });

  it("居中按完整视觉行计算，不随演唱进度改变字形位置", () => {
    const layout = buildWrappedLyricLayout(context, line("你好世"), { maxWidth: 50, fontSize: 20, centered: true });
    expect(layout.glyphs.map(glyph => glyph.x)).toEqual([5, 25, 15]);
    expect(layout.glyphs.map(glyph => glyph.logicalX)).toEqual([0, 20, 40]);
  });

  it("组合 emoji 作为一个字素，不拆散字符或丢失时间范围", () => {
    const layout = buildWrappedLyricLayout(context, line("A👩‍💻B", 0, 900), { maxWidth: 25, fontSize: 20, centered: false });
    expect(layout.glyphs.map(glyph => glyph.text)).toEqual(["A", "👩‍💻", "B"]);
    expect(layout.glyphs.map(glyph => [glyph.startTimeMs, glyph.endTimeMs])).toEqual([[0, 300], [300, 600], [600, 900]]);
    expect(new Set(layout.glyphs.map(glyph => glyph.y)).size).toBe(3);
  });
});
