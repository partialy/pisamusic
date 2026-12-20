import { describe, expect, it } from "vitest";
import {
  applyMainPlayerBuiltinPreset,
  applyMainPlayerCustomPreset,
  deleteMainPlayerCustomPreset,
  normalizeMainPlayerThemeSetting,
  patchMainPlayerSlots,
  saveMainPlayerCustomPreset,
} from "./mainPlayerPolicy";
import { createDefaultMainPlayerThemeSetting } from "./mainPlayerPresets";

describe("mainPlayerPolicy", () => {
  it("defaults to refreshed mode with winter snow at 120 FPS", () => {
    const def = normalizeMainPlayerThemeSetting(null);
    expect(def.mode).toBe("refreshed");
    expect(def.activePresetId).toBe("winter");
    expect(def.backdrop).toBe("winter");
    expect(def.particles).toBe("snow");
    expect(def.progressStyle).toBe("winter");
    expect(def.buttonMaterial).toBe("frozen");
    expect(def.targetFps).toBe(120);
    expect(def.backdropFps).toBe(30);
    expect(def.progressFps).toBe(60);
    expect(def.mouseField).toBe(true);
  });

  it("preserves independent classic mode and clamps invalid parameters", () => {
    const cfg = normalizeMainPlayerThemeSetting({
      mode: "classic",
      backdrop: "bad" as never,
      planetThumb: "bad" as never,
      density: 999,
      speed: 5,
      targetFps: 75 as never,
      backdropFps: 144 as never,
      progressFps: 10 as never,
    });
    expect(cfg.mode).toBe("classic");
    expect(cfg.backdrop).toBe("winter");
    expect(cfg.planetThumb).toBe("saturn");
    expect(cfg.density).toBe(120);
    expect(cfg.speed).toBe(30);
    expect(cfg.targetFps).toBe(120);
    expect(cfg.backdropFps).toBe(30);
    expect(cfg.progressFps).toBe(60);

    const customFps = normalizeMainPlayerThemeSetting({
      backdropFps: 90,
      progressFps: 30,
    });
    expect(customFps.backdropFps).toBe(90);
    expect(customFps.progressFps).toBe(30);
  });

  it("supports preset switching, inline slot mixing, and independent custom presets CRUD", () => {
    let cur = createDefaultMainPlayerThemeSetting();
    cur = applyMainPlayerBuiltinPreset(cur, "rainy");
    expect(cur.activePresetId).toBe("rainy");
    expect(cur.progressStyle).toBe("rainy");
    expect(cur.buttonMaterial).toBe("frosted");

    cur = patchMainPlayerSlots(cur, {
      backdrop: "planet",
      planetThumb: "comet",
      buttonMaterial: "liquid",
    });
    expect(cur.activePresetId).toBe("custom");
    expect(cur.backdrop).toBe("planet");
    expect(cur.planetThumb).toBe("comet");

    cur = saveMainPlayerCustomPreset(cur, "星际细雨", 1700000001000);
    expect(cur.customPresets).toHaveLength(1);
    const id = cur.customPresets[0].id;
    expect(cur.activePresetId).toBe(id);

    cur = applyMainPlayerBuiltinPreset(cur, "water");
    expect(cur.backdrop).toBe("water");

    cur = applyMainPlayerCustomPreset(cur, id);
    expect(cur.activePresetId).toBe(id);
    expect(cur.backdrop).toBe("planet");
    expect(cur.planetThumb).toBe("comet");

    cur = deleteMainPlayerCustomPreset(cur, id);
    expect(cur.customPresets).toHaveLength(0);
    expect(cur.activePresetId).toBe("custom");
  });

  it("supports rainy-sea builtin preset and migrates/clamps rainy-sea parameters", () => {
    const migrated = normalizeMainPlayerThemeSetting({
      mode: "refreshed",
      backdrop: "winter",
    });
    expect(migrated.rainySeaLightningEnabled).toBe(true);
    expect(migrated.rainySeaWindEnabled).toBe(true);
    expect(migrated.rainySeaWindAngleDeg).toBe(10);
    expect(migrated.rainySeaDropScale).toBe(1.0);
    expect(migrated.rainySeaForegroundRain).toBe(true);

    const clamped = normalizeMainPlayerThemeSetting({
      backdrop: "rainy-sea",
      rainySeaLightningEnabled: false,
      rainySeaWindEnabled: false,
      rainySeaWindAngleDeg: 99,
      rainySeaDropScale: 5.5,
      rainySeaForegroundRain: false,
    });
    expect(clamped.backdrop).toBe("rainy-sea");
    expect(clamped.rainySeaLightningEnabled).toBe(false);
    expect(clamped.rainySeaWindEnabled).toBe(false);
    expect(clamped.rainySeaWindAngleDeg).toBe(28);
    expect(clamped.rainySeaDropScale).toBe(2.0);
    expect(clamped.rainySeaForegroundRain).toBe(false);

    const applied = applyMainPlayerBuiltinPreset(createDefaultMainPlayerThemeSetting(), "rainy-sea");
    expect(applied.activePresetId).toBe("rainy-sea");
    expect(applied.backdrop).toBe("rainy-sea");
    expect(applied.particles).toBe("none");
    expect(applied.buttonMaterial).toBe("frosted");
  });

  it("supports image backdrop while keeping particles and rainy-sea independent", () => {
    const imgCfg = normalizeMainPlayerThemeSetting({
      mode: "refreshed",
      backdrop: "image",
      particles: "bubbles",
    });
    expect(imgCfg.backdrop).toBe("image");
    expect(imgCfg.particles).toBe("bubbles");

    const saved = saveMainPlayerCustomPreset(imgCfg, undefined, 1700000003000);
    expect(saved.customPresets[0].name).toContain("图片");
    expect(saved.customPresets[0].slots.backdrop).toBe("image");
    expect(saved.customPresets[0].slots.particles).toBe("bubbles");

    const switched = applyMainPlayerBuiltinPreset(saved, "rainy-sea");
    expect(switched.backdrop).toBe("rainy-sea");

    const restored = applyMainPlayerCustomPreset(switched, saved.customPresets[0].id);
    expect(restored.backdrop).toBe("image");
    expect(restored.particles).toBe("bubbles");
  });

  it("normalizes independent coverFrameStyle defaulting to frosted", () => {
    expect(normalizeMainPlayerThemeSetting(null).coverFrameStyle).toBe("frosted");
    expect(normalizeMainPlayerThemeSetting({ coverFrameStyle: "invalid" as never }).coverFrameStyle).toBe("frosted");
    expect(normalizeMainPlayerThemeSetting({ coverFrameStyle: "liquid" }).coverFrameStyle).toBe("liquid");
  });
});
