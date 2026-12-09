import { describe, expect, it } from "vitest";
import { getDefaultDesktopLyricStyleSettings } from "../desktopLyric/desktopLyricDefaults";
import { getDefaultLyricSetting, normalizeLyricSetting } from "../utils/lyricSettings";
import { PLAYER_LYRIC_STYLE_OPTIONS } from "./playerLyricConfig";

describe("播放页歌词样式配置", () => {
  it("迁移旧普通歌词选择、透明颜色和背景配置", () => {
    const setting = normalizeLyricSetting({
      useAMLyric: false, lyricFontColor: "rgba(80, 90, 100, 0.35)", currentLyricColor: "#38bdf8",
      lyricFontSize: 32, alignPosition: 0.3, backgroundMode: "image", customBackgroundImage: "data:image/png;base64,test",
    });
    expect(setting.style).toBe("default");
    expect(setting.styles.default).toEqual({ textColor: "rgba(80, 90, 100, 0.35)", highlightColor: "#38bdf8" });
    expect(setting.styles.amlyric.textColor).toBe("rgba(80, 90, 100, 0.35)");
    expect(setting.lyricFontSize).toBe(32);
    expect(setting.alignPosition).toBe(0.3);
    expect(setting.background.mode).toBe("image");
    expect(setting).not.toHaveProperty("useAMLyric");
  });

  it("迁移 AML 动效开关而不覆盖新的独立样式值", () => {
    const setting = normalizeLyricSetting({
      useAMLyric: true, useAMSpring: false, useAMScale: false, useAMBlur: false, hidePassedLines: true,
      lyricFontColor: "#111111", styles: { default: { textColor: "#222222" }, amlyric: { textColor: "#333333", scale: true } },
    });
    expect(setting.style).toBe("amlyric");
    expect(setting.styles.default.textColor).toBe("#222222");
    expect(setting.styles.amlyric).toEqual({ textColor: "#333333", spring: false, scale: true, blur: false, hidePassedLines: true });
  });

  it("七款参数经过保存和切换仍完整保留，新选择优先于旧开关", () => {
    const setting = normalizeLyricSetting({
      style: "ink", useAMLyric: true,
      styles: { ink: { featherWidth: 24, liftOffset: 6 }, neon: { flowSpeed: 1.8, colorMid: "#123456" } },
    });
    const reloaded = normalizeLyricSetting(JSON.parse(JSON.stringify(setting)));
    const switched = normalizeLyricSetting({ ...reloaded, style: "neon" });
    expect(reloaded).toEqual(setting);
    expect(reloaded.style).toBe("ink");
    expect(switched.styles.ink.featherWidth).toBe(24);
    expect(switched.styles.neon.flowSpeed).toBe(1.8);
    expect(Object.keys(switched.styles)).toHaveLength(8);
    expect(switched.styles).toHaveProperty("ocean");
    expect(switched.styles).not.toHaveProperty("particle");
    expect(PLAYER_LYRIC_STYLE_OPTIONS.map(item => item.value)).toHaveLength(8);
    expect(PLAYER_LYRIC_STYLE_OPTIONS.map(item => item.value)).toContain("ocean");
  });

  it("损坏或越界参数回退并保留其他有效字段", () => {
    const setting = normalizeLyricSetting({
      style: "particle", styles: { default: { textColor: "invalid" }, bounce: { jumpHeight: 900, jumpScale: -5 }, spotlight: { blurIntensity: "bad" } },
      lyricFontOpacity: Number.NaN, lyricFontSize: 900,
    });
    expect(setting.style).toBe("amlyric");
    expect(setting.styles.default.textColor).toBe("#ffffff");
    expect(setting.styles.bounce.jumpHeight).toBe(16);
    expect(setting.styles.bounce.jumpScale).toBe(1);
    expect(setting.styles.spotlight.blurIntensity).toBe(4);
    expect(setting.lyricFontSize).toBe(60);
    expect(setting.lyricFontOpacity).toBe(1);
    expect(normalizeLyricSetting([])).toEqual(getDefaultLyricSetting());
  });

  it("播放页与桌面默认参数不共享可变对象", () => {
    const player = getDefaultLyricSetting();
    const desktop = getDefaultDesktopLyricStyleSettings();
    player.styles.ink.liftOffset = 8;
    player.styles.default.textColor = "#000000";
    expect(desktop.ink.liftOffset).toBe(2.5);
    expect(getDefaultLyricSetting().styles.ink.liftOffset).toBe(2.5);
    expect(getDefaultLyricSetting().styles.default.textColor).toBe("#ffffff");
  });
});
