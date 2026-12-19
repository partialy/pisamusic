import { describe, expect, it } from "vitest";
import { buildLyricOutroLine, computeOutroErosionState } from "./lyricOutroEffect";

describe("lyricOutroEffect", () => {
  it("逐字模式下末字结束后剩余大于 5 秒时生成歌名-歌手收尾行", () => {
    const spec = buildLyricOutroLine({
      enabled: true,
      hasTimedEnds: true,
      songDurationMs: 20000,
      songName: "晴天",
      songArtist: "周杰伦",
      lines: [
        {
          startTimeMs: 10000,
          endTimeMs: 13500,
          text: "最后一句",
          words: [{ text: "最后一句", startTimeMs: 10000, endTimeMs: 13500 }],
        },
      ],
    });
    expect(spec).toEqual({
      text: "晴天 - 周杰伦",
      startTimeMs: 13500,
      endTimeMs: 20000,
    });
  });

  it("逐行 LRC 按末句 startTime + 4000ms 估算并校验 5 秒阈值", () => {
    const ok = buildLyricOutroLine({
      enabled: true,
      hasTimedEnds: false,
      songDurationMs: 20000,
      songName: "夜曲",
      songArtist: "周杰伦",
      lines: [{ startTimeMs: 10000, endTimeMs: 10000, text: "最后一句" }],
    });
    expect(ok).toEqual({
      text: "夜曲 - 周杰伦",
      startTimeMs: 14000,
      endTimeMs: 20000,
    });

    const tooShort = buildLyricOutroLine({
      enabled: true,
      hasTimedEnds: false,
      songDurationMs: 19000,
      songName: "夜曲",
      songArtist: "周杰伦",
      lines: [{ startTimeMs: 10000, endTimeMs: 10000, text: "最后一句" }],
    });
    expect(tooShort).toBeNull();
  });

  it("开关关闭或歌名歌手为空时不生成收尾行", () => {
    expect(
      buildLyricOutroLine({
        enabled: false,
        hasTimedEnds: true,
        songDurationMs: 30000,
        songName: "晴天",
        songArtist: "周杰伦",
        lines: [{ startTimeMs: 10000, endTimeMs: 12000, text: "最后一句" }],
      }),
    ).toBeNull();

    expect(
      buildLyricOutroLine({
        enabled: true,
        hasTimedEnds: true,
        songDurationMs: 30000,
        songName: "",
        songArtist: "",
        lines: [{ startTimeMs: 10000, endTimeMs: 12000, text: "最后一句" }],
      }),
    ).toBeNull();
  });

  it("KRC 末行头部 endTimeMs 被拉长到曲末但末字已唱完时仍正常触发，并剥离重复歌手前缀", () => {
    const spec = buildLyricOutroLine({
      enabled: true,
      hasTimedEnds: true,
      songDurationMs: 420000,
      songName: "禹豪 - 黄昏(DJ禹豪版)",
      songArtist: "禹豪",
      lines: [
        {
          startTimeMs: 313000,
          endTimeMs: 420000,
          text: "相爱已经幻灭",
          words: [{ text: "相爱已经幻灭", startTimeMs: 313000, endTimeMs: 316500 }],
        },
      ],
    });
    expect(spec).toEqual({
      text: "黄昏(DJ禹豪版) - 禹豪",
      startTimeMs: 316500,
      endTimeMs: 420000,
    });
  });

  it("亮相 1.2s 内保持 0 瓦解，之后线性推进至 1", () => {
    expect(computeOutroErosionState(0, 8000)).toEqual({ holdMs: 1200, erosionProgress: 0 });
    expect(computeOutroErosionState(1200, 8000)).toEqual({ holdMs: 1200, erosionProgress: 0 });
    expect(computeOutroErosionState(4600, 8000).erosionProgress).toBeCloseTo(0.5, 4);
    expect(computeOutroErosionState(8000, 8000).erosionProgress).toBe(1);
  });
});
