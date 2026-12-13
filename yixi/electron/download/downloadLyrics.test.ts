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

  it("将同时间戳的音译和翻译保留为副词，兼容缺行和反斜杠", () => {
    const lines = LyricParser.parseEnhancedLrc([
      "[00:20.680]前一句",
      "[00:20.699]<00:20.699>初<00:21.133>め<00:21.302>て<00:21.386>\\",
      "[00:20.699]<00:20.698>ha  <00:20.718>ji  <00:21.133>me  <00:21.302>te <00:21.386>\\",
      "[00:20.699]第一次\\",
      "[00:47.751]<00:47.751>Can <00:48.193>you?<00:48.408>\\",
      "[00:47.751]\\(可以吗?)\\",
      "[00:52.399]<00:52.399>忘<00:52.935>れ\\",
      "[00:52.399]<00:52.399>wa  <00:52.649>su  <00:52.935>re\\",
      "[00:55.225]<00:55.225>Oh<00:56.033>\\",
    ].join("\n"));

    expect(lines.map(({ startTime }) => startTime)).toEqual([20680, 20699, 47751, 52399, 55225]);
    expect(lines[1].words[0]).toEqual({ startTime: 20699, endTime: 21133, word: "初" });
    expect(lines[1].endTime).toBe(21386);
    expect(lines[3].words.at(-1)).toEqual({ startTime: 52935, endTime: 55225, word: "れ" });

    const tlyric = LyricParser.toLrc(lines, "translatedLyric");
    const romalrc = LyricParser.toLrc(lines, "romanLyric");
    expect(tlyric).toBe("[00:20.699]第一次\n[00:47.751](可以吗?)");
    expect(romalrc).toBe("[00:20.699]ha  ji  me  te\n[00:52.399]wa  su  re");

    const lrc = LyricParser.toLrc(lines);
    const krc = LyricParser.toYrc(lines);
    for (const main of [LyricParser.parseLrc(lrc), LyricParser.parseYrc(krc)]) {
      const withTranslation = LyricParser.attachSecondaryLyrics(main, tlyric, "translatedLyric");
      const withSecondary = LyricParser.attachSecondaryLyrics(withTranslation, romalrc, "romanLyric");
      expect(withSecondary.map(({ translatedLyric }) => translatedLyric)).toEqual([undefined, "第一次", "(可以吗?)", undefined, undefined]);
      expect(withSecondary.map(({ romanLyric }) => romanLyric)).toEqual([undefined, "ha  ji  me  te", undefined, "wa  su  re", undefined]);
    }
    const { standardLrc } = buildDownloadLyrics("cloud", { krc, lrc });
    expect(standardLrc).toBe("[00:20.680]前一句\n[00:20.699]初めて\n[00:47.751]Can you?\n[00:52.399]忘れ\n[00:55.225]Oh");
  });
});
