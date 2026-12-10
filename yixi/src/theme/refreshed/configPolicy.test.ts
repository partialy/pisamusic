import { describe, expect, it } from "vitest";
import {
  applyBuiltinPresetToSetting,
  applyCustomPresetToSetting,
  deleteCustomPresetFromSetting,
  normalizeDensity,
  normalizeRefreshedSetting,
  normalizeTargetFps,
  patchRefreshedSlots,
  saveCustomPresetToSetting,
} from "./configPolicy";
import { createDefaultRefreshedSetting } from "./presets";

describe("refreshed theme configPolicy", () => {
  it("normalizes missing or invalid fields back to safe defaults (120 FPS, rainy)", () => {
    const def = normalizeRefreshedSetting(null);
    expect(def.activePresetId).toBe("rainy");
    expect(def.backdrop).toBe("rainy");
    expect(def.weatherEffect).toBe("rain");
    expect(def.progressStyle).toBe("rainy");
    expect(def.targetFps).toBe(120);
    expect(def.density).toBe(85);
    expect(def.upperWeatherEnabled).toBe(true);

    const sanitized = normalizeRefreshedSetting({
      backdrop: "invalid" as never,
      weatherEffect: "invalid" as never,
      targetFps: 144 as never,
      density: 999,
      tint: "not-a-color",
    });
    expect(sanitized.backdrop).toBe("rainy");
    expect(sanitized.weatherEffect).toBe("rain");
    expect(sanitized.targetFps).toBe(120);
    expect(sanitized.density).toBe(125);
    expect(sanitized.tint).toBe("#38bdf8");
  });

  it("supports all 5 target FPS tiers and clamps density", () => {
    expect(normalizeTargetFps(120)).toBe(120);
    expect(normalizeTargetFps(90)).toBe(90);
    expect(normalizeTargetFps(60)).toBe(60);
    expect(normalizeTargetFps(30)).toBe(30);
    expect(normalizeTargetFps(20)).toBe(20);
    expect(normalizeTargetFps(45, 60)).toBe(60);

    expect(normalizeDensity(10)).toBe(25);
    expect(normalizeDensity(100)).toBe(100);
    expect(normalizeDensity(200)).toBe(125);
  });

  it("applies built-in presets and marks inline slot edits as custom", () => {
    const base = createDefaultRefreshedSetting();
    const winter = applyBuiltinPresetToSetting(base, "winter");
    expect(winter.activePresetId).toBe("winter");
    expect(winter.backdrop).toBe("winter");
    expect(winter.weatherEffect).toBe("snow");
    expect(winter.barSurface).toBe("frozen");

    const mixed = patchRefreshedSlots(winter, {
      barSurface: "liquid",
      progressStyle: "rainy",
    });
    expect(mixed.activePresetId).toBe("custom");
    expect(mixed.backdrop).toBe("winter");
    expect(mixed.barSurface).toBe("liquid");
    expect(mixed.progressStyle).toBe("rainy");
  });

  it("creates, applies, and deletes custom presets cleanly", () => {
    let setting = createDefaultRefreshedSetting();
    setting = patchRefreshedSlots(setting, {
      backdrop: "water",
      weatherEffect: "snow",
      barSurface: "liquid",
      tint: "#22d3ee",
    });
    setting = saveCustomPresetToSetting(setting, "深海飘雪", 1700000000000);
    expect(setting.customPresets).toHaveLength(1);
    const savedId = setting.customPresets[0].id;
    expect(setting.activePresetId).toBe(savedId);
    expect(setting.customPresets[0].name).toBe("深海飘雪");

    setting = applyBuiltinPresetToSetting(setting, "planet");
    expect(setting.backdrop).toBe("planet");

    setting = applyCustomPresetToSetting(setting, savedId);
    expect(setting.activePresetId).toBe(savedId);
    expect(setting.backdrop).toBe("water");
    expect(setting.weatherEffect).toBe("snow");

    setting = deleteCustomPresetFromSetting(setting, savedId);
    expect(setting.customPresets).toHaveLength(0);
    expect(setting.activePresetId).toBe("custom");
  });
});
