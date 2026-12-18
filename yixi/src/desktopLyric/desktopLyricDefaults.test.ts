import { describe, expect, it } from "vitest";
import {
  getDefaultDesktopLyricSetting,
  mergeDesktopLyricSetting,
  normalizeDesktopLyricSetting,
} from "./desktopLyricDefaults";

describe("desktopLyricDefaults", () => {
  it("默认返回 classic/default 样式并包含 7 套独立配置", () => {
    const setting = getDefaultDesktopLyricSetting();
    expect(setting.style).toBe("default");
    expect(setting.styles.default.textColor).toBe("#f5f7fb");
    expect(setting.styles.typewriter.lineRevealDurationMs).toBe(600);
    expect(setting.styles.neon.lineRevealDurationMs).toBe(650);
    expect(setting.styles.particle.particleDensity).toBe("balanced");
  });

  it("自动将旧版顶层配置迁移至 styles.default 并保持双向兼容", () => {
    const migrated = normalizeDesktopLyricSetting({
      fontSize: 44,
      textColor: "#112233",
      highlightColor: "#445566",
      animationEnabled: false,
      wordScaleEnabled: false,
    });

    expect(migrated.style).toBe("default");
    expect(migrated.fontSize).toBe(44);
    expect(migrated.styles.default).toEqual({
      textColor: "#112233",
      highlightColor: "#445566",
      animationEnabled: false,
      wordScaleEnabled: false,
    });
    expect(migrated.textColor).toBe("#112233");
    expect(migrated.highlightColor).toBe("#445566");
  });

  it("mergeDesktopLyricSetting 深度合并子样式补丁且不覆盖同样式其他属性", () => {
    const base = getDefaultDesktopLyricSetting();
    const updated = mergeDesktopLyricSetting(base, {
      style: "neon",
      styles: {
        neon: {
          lineRevealDurationMs: 850,
        },
      },
    });

    expect(updated.style).toBe("neon");
    expect(updated.styles.neon.lineRevealDurationMs).toBe(850);
    expect(updated.styles.neon.colorStart).toBe(base.styles.neon.colorStart);
    expect(updated.styles.typewriter.lineRevealDurationMs).toBe(600);
  });

  it("非法样式 ID 回退为 default 且数值参数被裁剪在安全区间内", () => {
    const normalized = normalizeDesktopLyricSetting({
      style: "unknown-style",
      fontSize: 999,
      styles: {
        typewriter: { lineRevealDurationMs: 20 },
        neon: { lineRevealDurationMs: 5000, flowSpeed: 10 },
      },
    });

    expect(normalized.style).toBe("default");
    expect(normalized.fontSize).toBe(64);
    expect(normalized.styles.typewriter.lineRevealDurationMs).toBe(150);
    expect(normalized.styles.neon.lineRevealDurationMs).toBe(1500);
    expect(normalized.styles.neon.flowSpeed).toBe(2);
  });
});
