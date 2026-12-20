import { describe, expect, it } from "vitest";
import {
  applyBuiltinPresetToSetting,
  applyCustomPresetToSetting,
  deleteCustomPresetFromSetting,
  normalizeDensity,
  normalizeRefreshedSetting,
  normalizeTargetFps,
  patchRefreshedSlots,
  resolveOneTimeRefreshedDefaultMigration,
  saveCustomPresetToSetting,
} from "./configPolicy";
import { createDefaultRefreshedSetting, REFRESHED_DEFAULT_MIGRATION_VERSION } from "./presets";

describe("refreshed theme configPolicy", () => {
  it("normalizes missing or invalid fields back to safe defaults (120 FPS, winter snow)", () => {
    const def = normalizeRefreshedSetting(null);
    expect(def.activePresetId).toBe("winter");
    expect(def.backdrop).toBe("winter");
    expect(def.weatherEffect).toBe("snow");
    expect(def.progressStyle).toBe("winter");
    expect(def.barSurface).toBe("frozen");
    expect(def.targetFps).toBe(120);
    expect(def.backdropFps).toBe(30);
    expect(def.barFxFps).toBe(60);
    expect(def.density).toBe(85);
    expect(def.upperWeatherEnabled).toBe(true);

    const sanitized = normalizeRefreshedSetting({
      backdrop: "invalid" as never,
      weatherEffect: "invalid" as never,
      targetFps: 144 as never,
      backdropFps: 999 as never,
      barFxFps: 15 as never,
      density: 999,
      tint: "not-a-color",
    });
    expect(sanitized.backdrop).toBe("winter");
    expect(sanitized.weatherEffect).toBe("snow");
    expect(sanitized.targetFps).toBe(120);
    expect(sanitized.backdropFps).toBe(30);
    expect(sanitized.barFxFps).toBe(60);
    expect(sanitized.density).toBe(125);
    expect(sanitized.tint).toBe("#93c5fd");

    const customFps = normalizeRefreshedSetting({
      backdropFps: 60,
      barFxFps: 90,
    });
    expect(customFps.backdropFps).toBe(60);
    expect(customFps.barFxFps).toBe(90);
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
    const rainy = applyBuiltinPresetToSetting(base, "rainy");
    expect(rainy.activePresetId).toBe("rainy");
    expect(rainy.backdrop).toBe("rainy");
    expect(rainy.weatherEffect).toBe("rain");
    expect(rainy.barSurface).toBe("frosted");

    const mixed = patchRefreshedSlots(rainy, {
      barSurface: "liquid",
      progressStyle: "winter",
    });
    expect(mixed.activePresetId).toBe("custom");
    expect(mixed.backdrop).toBe("rainy");
    expect(mixed.barSurface).toBe("liquid");
    expect(mixed.progressStyle).toBe("winter");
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

  it("migrates all existing and fresh installs to refreshed (winter) exactly once and preserves later user changes", () => {
    // 1. Fresh install (null) -> refreshed winter, didMigrate = true
    const fresh = resolveOneTimeRefreshedDefaultMigration(null);
    expect(fresh.didMigrate).toBe(true);
    expect(fresh.backgroundMode).toBe("refreshed");
    expect(fresh.refreshed.activePresetId).toBe("winter");
    expect(fresh.refreshed.weatherEffect).toBe("snow");
    expect(fresh.migrationVersion).toBe(REFRESHED_DEFAULT_MIGRATION_VERSION);

    // 2. Old install (color mode, no migration version) -> one-time switch to refreshed winter
    const oldUpgrade = resolveOneTimeRefreshedDefaultMigration({
      backgroundMode: "color",
    });
    expect(oldUpgrade.didMigrate).toBe(true);
    expect(oldUpgrade.backgroundMode).toBe("refreshed");
    expect(oldUpgrade.refreshed.activePresetId).toBe("winter");

    // 3. After migration completed, user switches back to color or image -> respected permanently
    const userBackToColor = resolveOneTimeRefreshedDefaultMigration({
      backgroundMode: "color",
      refreshedDefaultMigrationVersion: REFRESHED_DEFAULT_MIGRATION_VERSION,
    });
    expect(userBackToColor.didMigrate).toBe(false);
    expect(userBackToColor.backgroundMode).toBe("color");

    const userBackToImage = resolveOneTimeRefreshedDefaultMigration({
      backgroundMode: "image",
      refreshedDefaultMigrationVersion: REFRESHED_DEFAULT_MIGRATION_VERSION,
    });
    expect(userBackToImage.didMigrate).toBe(false);
    expect(userBackToImage.backgroundMode).toBe("image");
  });

  it("supports image backdrop with clamped imageMask and custom preset label", () => {
    const def = normalizeRefreshedSetting(null);
    expect(def.imageMask).toBe(32);

    const low = normalizeRefreshedSetting({ backdrop: "image", imageMask: -10 });
    expect(low.backdrop).toBe("image");
    expect(low.imageMask).toBe(0);

    const high = normalizeRefreshedSetting({ backdrop: "image", imageMask: 99 });
    expect(high.backdrop).toBe("image");
    expect(high.imageMask).toBe(80);

    const withImage = patchRefreshedSlots(def, {
      backdrop: "image",
      weatherEffect: "snow",
    });
    expect(withImage.activePresetId).toBe("custom");
    expect(withImage.backdrop).toBe("image");
    expect(withImage.weatherEffect).toBe("snow");

    const saved = saveCustomPresetToSetting(withImage, undefined, 1700000002000);
    expect(saved.customPresets[0].name).toContain("图片");
    expect(saved.customPresets[0].slots.backdrop).toBe("image");
    expect(saved.customPresets[0].slots.weatherEffect).toBe("snow");

    const restored = applyCustomPresetToSetting(
      applyBuiltinPresetToSetting(saved, "water"),
      saved.customPresets[0].id
    );
    expect(restored.backdrop).toBe("image");
    expect(restored.weatherEffect).toBe("snow");
  });
});
