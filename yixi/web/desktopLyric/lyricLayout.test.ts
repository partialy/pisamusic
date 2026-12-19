import { describe, expect, it } from "vitest";
import { buildLineLayout, findLineIndex, type TextMeasure } from "./lyricLayout";
import type { DesktopLyricLine } from "../../src/types/desktopLyric";

const mockMeasure: TextMeasure = {
  measure: (text: string) => text.length * 10,
};

describe("lyricLayout", () => {
  it("builds layout for word-timed lines (KRC/YRC)", () => {
    const line: DesktopLyricLine = {
      text: "你好世界",
      startTimeMs: 1000,
      endTimeMs: 3000,
      words: [
        { text: "你好", startTimeMs: 1000, endTimeMs: 2000 },
        { text: "世界", startTimeMs: 2000, endTimeMs: 3000 },
      ],
    };

    const layout = buildLineLayout(line, mockMeasure);
    expect(layout.totalWidth).toBe(40);
    expect(layout.runs).toHaveLength(2);
    expect(layout.runs[0]).toEqual({
      text: "你好",
      x: 0,
      width: 20,
      startTimeMs: 1000,
      endTimeMs: 2000,
    });
    expect(layout.runs[1]).toEqual({
      text: "世界",
      x: 20,
      width: 20,
      startTimeMs: 2000,
      endTimeMs: 3000,
    });
  });

  it("builds layout for line-timed lines (LRC without words)", () => {
    const line: DesktopLyricLine = {
      text: "这是一行纯文本歌词",
      startTimeMs: 1000,
      endTimeMs: 5000,
      words: [],
    };

    const layout = buildLineLayout(line, mockMeasure);
    expect(layout.totalWidth).toBe(90);
    expect(layout.runs).toHaveLength(1);
    expect(layout.runs[0]).toEqual({
      text: "这是一行纯文本歌词",
      x: 0,
      width: 90,
      startTimeMs: 1000,
      endTimeMs: 5000,
    });
  });

  it("handles null or empty lines gracefully", () => {
    const layout = buildLineLayout(null, mockMeasure);
    expect(layout.totalWidth).toBe(0);
    expect(layout.runs).toHaveLength(0);
  });

  describe("findLineIndex", () => {
    const lines: DesktopLyricLine[] = [
      { text: "第一行", startTimeMs: 1000, endTimeMs: 3000, words: [] },
      { text: "第二行", startTimeMs: 3000, endTimeMs: 5000, words: [] },
      { text: "第三行", startTimeMs: 5000, endTimeMs: 8000, words: [] },
    ];

    it("returns -1 for empty line array", () => {
      expect(findLineIndex([], 1000)).toBe(-1);
    });

    it("returns 0 before the first line starts", () => {
      expect(findLineIndex(lines, 500)).toBe(0);
    });

    it("returns correct index for in-between timestamps", () => {
      expect(findLineIndex(lines, 1500)).toBe(0);
      expect(findLineIndex(lines, 3000)).toBe(1);
      expect(findLineIndex(lines, 4500)).toBe(1);
      expect(findLineIndex(lines, 5000)).toBe(2);
    });

    it("returns the last index past the end of lyrics", () => {
      expect(findLineIndex(lines, 10000)).toBe(2);
    });

    it("efficiently uses hint index on sequential playback", () => {
      expect(findLineIndex(lines, 3200, 1)).toBe(1);
      expect(findLineIndex(lines, 5200, 1)).toBe(2);
    });
  });
});
