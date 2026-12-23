import { describe, expect, it } from "vitest";
import {
  buildDesktopLyricPayload,
  isClockJumpDiscontinuity,
  secondsToMilliseconds,
} from "./desktopLyricBridge";

describe("desktopLyricBridge", () => {
  it("converts seconds to milliseconds strictly", () => {
    expect(secondsToMilliseconds(1001)).toBe(1_001_000);
    expect(secondsToMilliseconds(Number.NaN)).toBe(0);
    expect(secondsToMilliseconds(-5)).toBe(0);
    expect(secondsToMilliseconds(0)).toBe(0);
    expect(secondsToMilliseconds(12.3456)).toBe(12346);
  });

  it("builds line-level payload when useWordTiming is false", () => {
    const payload = buildDesktopLyricPayload({
      useWordTiming: false,
      lines: [
        {
          startTime: 1000,
          endTime: 3000,
          words: [{ word: "第一句", startTime: 1000, endTime: 3000 }],
        },
        {
          startTime: 3000,
          endTime: 5000,
          words: [{ word: "第二句", startTime: 3000, endTime: 5000 }],
        },
      ],
    });

    expect(payload.kind).toBe("line");
    expect(payload.lines).toHaveLength(2);
    expect(payload.lines[0]).toMatchObject({
      text: "第一句",
      startTimeMs: 1000,
      endTimeMs: 3000,
      words: [],
    });
    expect(payload.lines[1]).toMatchObject({
      text: "第二句",
      startTimeMs: 3000,
      endTimeMs: 5000,
      words: [],
    });
  });

  it("builds word-level payload when useWordTiming is true with valid words", () => {
    const payload = buildDesktopLyricPayload({
      useWordTiming: true,
      lines: [
        {
          startTime: 1000,
          endTime: 2000,
          words: [
            { word: "你", startTime: 1000, endTime: 1500 },
            { word: "好", startTime: 1500, endTime: 2000 },
          ],
        },
      ],
    });

    expect(payload.kind).toBe("word");
    expect(payload.lines).toHaveLength(1);
    expect(payload.lines[0].text).toBe("你好");
    expect(payload.lines[0].startTimeMs).toBe(1000);
    expect(payload.lines[0].endTimeMs).toBe(2000);
    expect(payload.lines[0].words).toEqual([
      { text: "你", startTimeMs: 1000, endTimeMs: 1500 },
      { text: "好", startTimeMs: 1500, endTimeMs: 2000 },
    ]);
  });

  it("falls back to line-level when lines are empty or invalid", () => {
    const emptyPayload = buildDesktopLyricPayload({
      useWordTiming: true,
      lines: [],
    });
    expect(emptyPayload.kind).toBe("line");
    expect(emptyPayload.lines).toEqual([]);
  });

  it("detects seek discontinuities accurately", () => {
    // 初始同步或暂停状态下时间变化必须视为 discontinuity
    expect(isClockJumpDiscontinuity(-1, 0, 1000, 100, true, 1)).toBe(true);
    expect(isClockJumpDiscontinuity(1000, 100, 1200, 300, false, 1)).toBe(true);

    // 正常播放与小抖动
    expect(isClockJumpDiscontinuity(1000, 100, 1300, 400, true, 1)).toBe(false);
    expect(isClockJumpDiscontinuity(1000, 100, 1380, 400, true, 1)).toBe(false);
    expect(isClockJumpDiscontinuity(1000, 100, 1600, 400, true, 2)).toBe(false);

    // 正向 / 反向 Seek
    expect(isClockJumpDiscontinuity(1000, 100, 2000, 400, true, 1)).toBe(true);
    expect(isClockJumpDiscontinuity(1000, 100, 900, 400, true, 1)).toBe(true);
  });
});
