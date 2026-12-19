import { describe, expect, it } from "vitest";
import type { DesktopLyricPayload } from "../../src/types/desktopLyric";
import {
  buildDesktopLyricInterludes,
  computeDesktopInterludeDotState,
  findActiveDesktopInterlude,
} from "./interludeDots";

describe("desktopLyric/interludeDots", () => {
  it("逐字模式下支持大于 5 秒的前奏、句间与重叠人声判断", () => {
    const payload: DesktopLyricPayload = {
      kind: "word",
      lines: [
        {
          startTimeMs: 6200,
          endTimeMs: 9000,
          text: "第一句",
          words: [{ text: "第一句", startTimeMs: 6200, endTimeMs: 9000 }],
        },
        {
          startTimeMs: 12000,
          endTimeMs: 15000,
          text: "第二句",
          words: [{ text: "第二句", startTimeMs: 12000, endTimeMs: 15000 }],
        },
        {
          startTimeMs: 21500,
          endTimeMs: 24000,
          text: "第三句",
          words: [{ text: "第三句", startTimeMs: 21500, endTimeMs: 24000 }],
        },
      ],
    };

    const interludes = buildDesktopLyricInterludes(payload);
    expect(interludes).toEqual([
      { startMs: 0, endMs: 6200, nextLineIndex: 0 },
      { startMs: 15000, endMs: 21500, nextLineIndex: 2 },
    ]);
  });

  it("逐行模式下仅判断首句前奏", () => {
    const payload: DesktopLyricPayload = {
      kind: "line",
      lines: [
        { startTimeMs: 7000, endTimeMs: 10000, text: "A", words: [] },
        { startTimeMs: 18000, endTimeMs: 21000, text: "B", words: [] },
      ],
    };

    const interludes = buildDesktopLyricInterludes(payload);
    expect(interludes).toEqual([{ startMs: 0, endMs: 7000, nextLineIndex: 0 }]);
  });

  it("findActiveDesktopInterlude 精确命中 [startMs, endMs) 区间", () => {
    const interludes = [{ startMs: 10000, endMs: 16000, nextLineIndex: 2 }];
    expect(findActiveDesktopInterlude(interludes, 9999)).toBeNull();
    expect(findActiveDesktopInterlude(interludes, 10000)).toEqual(interludes[0]);
    expect(findActiveDesktopInterlude(interludes, 15999)).toEqual(interludes[0]);
    expect(findActiveDesktopInterlude(interludes, 16000)).toBeNull();
  });

  it("computeDesktopInterludeDotState 按进度依次点亮并支持淡入淡出与呼吸", () => {
    const start = computeDesktopInterludeDotState(0, 6000, false);
    expect(start.fade).toBe(0);
    expect(start.opacities[0]).toBeCloseTo(0.25, 4);
    expect(start.opacities[1]).toBeCloseTo(0.25, 4);
    expect(start.opacities[2]).toBeCloseTo(0.25, 4);

    const mid = computeDesktopInterludeDotState(3000, 6000, false);
    expect(mid.fade).toBe(1);
    expect(mid.opacities[0]).toBeCloseTo(1, 4);
    expect(mid.opacities[2]).toBeLessThan(1);

    const reduced = computeDesktopInterludeDotState(0, 6000, true);
    expect(reduced.fade).toBe(1);
    expect(reduced.scale).toBe(1);
  });
});
