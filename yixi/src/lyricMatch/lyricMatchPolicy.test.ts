import { describe, it, expect } from "vitest";
import { hasDurationMismatch, lyricPreview, makeLimiter, normalizeLocalPath } from "./lyricMatchPolicy";

describe("manual lyric policy", () => {
  it("validates text, secondary lyrics and duration warning", () => {
    const preview = lyricPreview({
      krc: "",
      lrc: "[00:01.00]Hello\n[01:05.20]World",
      tlyric: "[00:01.00]你好\n[01:05.20]世界",
      romalrc: "[00:01.00]he-lo",
    });
    expect(preview).toMatchObject({
      text: "Hello\nWorld",
      format: "LRC",
      translation: true,
      romanization: true,
    });
    expect(preview?.lines).toEqual([
      { startTime: 1000, timeText: "00:01", text: "Hello", translation: "你好", romanization: "he-lo" },
      { startTime: 65200, timeText: "01:05", text: "World", translation: "世界" },
    ]);
    expect(lyricPreview({ krc: "", lrc: "" })).toBeNull();
    expect(hasDurationMismatch(100000, 108000)).toBe(false);
    expect(hasDurationMismatch(100000, 108001)).toBe(true);
    expect(normalizeLocalPath("C:/A.mp3")).toBe("c:/a.mp3");
    expect(normalizeLocalPath("/A.mp3")).toBe("/A.mp3");
  });

  it("bounds concurrency", async () => {
    const limit = makeLimiter(3);
    let active = 0;
    let peak = 0;
    await Promise.all(
      Array.from({ length: 9 }, () =>
        limit(async () => {
          peak = Math.max(peak, ++active);
          await new Promise((r) => setTimeout(r, 2));
          active--;
        })
      )
    );
    expect(peak).toBe(3);
  });
});
