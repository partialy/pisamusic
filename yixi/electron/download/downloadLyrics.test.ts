import { describe, expect, it } from "vitest";
import { LyricParser } from "../../src/utils/common/LyricParser";
import { buildDownloadLyrics, selectDownloadLyrics } from "./downloadLyrics";

describe("云盘增强 LRC", () => {
  it("保留英文空格、行尾时间与普通逐行歌词", () => {
    const lines = LyricParser.parseEnhancedLrc([
      "\uFEFF[00:00.83]<00:00.83>小<00:01.08>：<00:01.23>I <00:01.33>love <00:01.53>you<00:02.74>\\",
      "[00:03.65]普通歌词",
      "[01:06.24]<01:06.24>晚<01:06.500>安",
    ].join("\r\n"));

    expect(lines[0].words.map(({ word }) => word)).toEqual(["小", "：", "I ", "love ", "you"]);
    expect(lines[0].words.at(-1)).toEqual({ startTime: 1530, endTime: 2740, word: "you" });
    expect(lines[0].endTime).toBe(2740);
    expect(lines[1].words).toHaveLength(1);
    expect(lines[2].words[0]).toEqual({ startTime: 66240, endTime: 66500, word: "晚" });

    const { assets, standardLrc } = buildDownloadLyrics("cloud", {
      krc: LyricParser.toYrc(lines),
      lrc: LyricParser.toLrc(lines),
    });
    expect(standardLrc).toBe("[00:00.830]小：I love you\n[00:03.650]普通歌词\n[01:06.240]晚安");
    const [wordAsset] = selectDownloadLyrics(assets, "word");
    expect(wordAsset.format).toBe("yrc");
    expect(LyricParser.parseYrc(wordAsset.text)).toEqual(lines);
    expect(selectDownloadLyrics(assets, "line")).toEqual([{ format: "lrc", text: standardLrc }]);
  });

  it("普通 LRC 与纯文本沿用原有解析路径", () => {
    expect(LyricParser.parseEnhancedLrc("[00:01.00]普通歌词")).toEqual([]);
    expect(LyricParser.parseEnhancedLrc("没有行时间的 <01:06.24> 文本")).toEqual([]);
  });
});
