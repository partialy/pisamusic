import { describe, expect, it } from "vitest";
import type { EffectGlyph } from "./lyricStyleEffects";
import {
  buildRowSweepTimeline,
  computeRowSweepCenter,
  computeSecondarySweepCenter,
  computeV2GlyphLiftY,
  createRowSweepCursor,
  resolveDefaultUnlitColor,
} from "./lyricSweepMask";

function makeGlyph(
  text: string,
  x: number,
  width: number,
  startTimeMs: number,
  endTimeMs: number,
): EffectGlyph {
  return {
    text,
    x,
    y: 44,
    width,
    logicalX: x,
    startTimeMs,
    endTimeMs,
  };
}

describe("lyricSweepMask", () => {
  it("首尾段分别向外延展半个软边宽度并按字形坐标线性推进", () => {
    const glyphs = [
      makeGlyph("你", 100, 40, 1000, 1400),
      makeGlyph("好", 140, 40, 1400, 1800),
    ];
    const timeline = buildRowSweepTimeline(glyphs, 20);
    const cursor = createRowSweepCursor();

    // 首帧未开始：位于首字左端向外延展半个 fadeWidth (100 - 10 = 90)
    expect(computeRowSweepCenter(timeline, 900, cursor)).toBeCloseTo(90, 4);
    // 第一段中点：from=90, to=140 -> 115
    expect(computeRowSweepCenter(timeline, 1200, cursor)).toBeCloseTo(115, 4);
    // 第二段中点：from=140, to=190 (180 + 10) -> 165
    expect(computeRowSweepCenter(timeline, 1600, cursor)).toBeCloseTo(165, 4);
    // 末帧结束：位于末字右端向外延展半个 fadeWidth (180 + 10 = 190)
    expect(computeRowSweepCenter(timeline, 2000, cursor)).toBeCloseTo(190, 4);
  });

  it("支持回退与大跨度 seek 的二分重定位", () => {
    const glyphs = [
      makeGlyph("A", 0, 20, 1000, 1500),
      makeGlyph("B", 20, 20, 1500, 2000),
      makeGlyph("C", 40, 20, 5000, 5500),
    ];
    const timeline = buildRowSweepTimeline(glyphs, 10);
    const cursor = createRowSweepCursor();

    // 大跨度向前跳到 5250ms（超过 1000ms 阈值）
    expect(computeRowSweepCenter(timeline, 5250, cursor)).toBeCloseTo(52.5, 4);
    expect(cursor.index).toBe(2);

    // 向回 seek 到 1250ms
    expect(computeRowSweepCenter(timeline, 1250, cursor)).toBeCloseTo(7.5, 4);
    expect(cursor.index).toBe(0);
  });

  it("700ms 二次缓出微浮起曲线边界正确", () => {
    expect(computeV2GlyphLiftY(999, 1000, 2.4)).toBe(0);
    expect(computeV2GlyphLiftY(1000, 1000, 2.4)).toBe(0);
    // 350ms 为一半时长，1 - 0.5^2 = 0.75
    expect(computeV2GlyphLiftY(1350, 1000, 2.4)).toBeCloseTo(-1.8, 4);
    expect(computeV2GlyphLiftY(1700, 1000, 2.4)).toBeCloseTo(-2.4, 4);
    expect(computeV2GlyphLiftY(2500, 1000, 2.4)).toBeCloseTo(-2.4, 4);
  });

  it("副歌词跨折行连续扫光中心首尾延展半个软边", () => {
    expect(computeSecondarySweepCenter(0, 200, 20)).toBeCloseTo(-10, 4);
    expect(computeSecondarySweepCenter(0.5, 200, 20)).toBeCloseTo(100, 4);
    expect(computeSecondarySweepCenter(1, 200, 20)).toBeCloseTo(210, 4);
  });

  it("默认同色白配置自动降低当前行未亮底色透明度，异色或已透明配置保持原样", () => {
    expect(resolveDefaultUnlitColor("#ffffff", "#ffffff")).toBe("rgba(255, 255, 255, 0.320)");
    expect(resolveDefaultUnlitColor("#9ca3af", "#ffffff")).toBe("#9ca3af");
    expect(resolveDefaultUnlitColor("rgba(255, 255, 255, 0.4)", "#ffffff")).toBe("rgba(255, 255, 255, 0.4)");
  });
});
