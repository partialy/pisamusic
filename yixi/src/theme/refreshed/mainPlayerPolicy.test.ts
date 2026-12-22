import { describe, expect, it } from "vitest";
import {
  applyMainPlayerBuiltinPreset,
  applyMainPlayerCustomPreset,
  deleteMainPlayerCustomPreset,
  normalizeMainPlayerThemeSetting,
  patchMainPlayerSlots,
  renameMainPlayerCustomPreset,
  saveMainPlayerCustomPreset,
  updateMainPlayerCustomPreset,
} from "./mainPlayerPolicy";
import {
  createDefaultMainPlayerThemeSetting,
  MAX_CUSTOM_MAIN_PLAYER_PRESETS,
} from "./mainPlayerPresets";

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

  it("normalizes legacy classic backdrop to flow, supports dynamic backdrop, and clamps invalid parameters", () => {
    const cfg = normalizeMainPlayerThemeSetting({
      mode: "classic",
      backdrop: "classic",
      planetThumb: "bad" as never,
      density: 999,
      speed: 5,
      targetFps: 75 as never,
      backdropFps: 144 as never,
      progressFps: 10 as never,
    });
    expect(cfg.mode).toBe("classic");
    expect(cfg.backdrop).toBe("flow");
    expect(cfg.planetThumb).toBe("saturn");
    expect(cfg.density).toBe(120);
    expect(cfg.speed).toBe(30);
    expect(cfg.targetFps).toBe(120);
    expect(cfg.backdropFps).toBe(30);
    expect(cfg.progressFps).toBe(60);

    const dynamicCfg = normalizeMainPlayerThemeSetting({
      backdrop: "dynamic",
      particles: "stardust",
      backdropFps: 90,
      progressFps: 30,
    });
    expect(dynamicCfg.backdrop).toBe("dynamic");
    expect(dynamicCfg.particles).toBe("stardust");
    expect(dynamicCfg.backdropFps).toBe(90);
    expect(dynamicCfg.progressFps).toBe(30);
  });

  it("supports cover-flow built-in preset and modular mixing on top of flow/dynamic backdrops", () => {
    const base = createDefaultMainPlayerThemeSetting();
    const coverFlow = applyMainPlayerBuiltinPreset(base, "cover-flow");
    expect(coverFlow.activePresetId).toBe("cover-flow");
    expect(coverFlow.backdrop).toBe("flow");
    expect(coverFlow.particles).toBe("none");
    expect(coverFlow.progressStyle).toBe("classic");
    expect(coverFlow.buttonMaterial).toBe("frosted");

    const mixed = patchMainPlayerSlots(coverFlow, {
      particles: "bubbles",
      progressStyle: "water",
      buttonMaterial: "liquid",
    });
    expect(mixed.activePresetId).toBe("custom");
    expect(mixed.backdrop).toBe("flow");
    expect(mixed.particles).toBe("bubbles");
    expect(mixed.progressStyle).toBe("water");
    expect(mixed.buttonMaterial).toBe("liquid");
  });

  it("supports preset switching, full extras snapshot, overwrite, rename, and independent custom presets CRUD", () => {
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
    cur = {
      ...cur,
      density: 115,
      speed: 140,
      targetFps: 90,
      backdropFps: 60,
      progressFps: 90,
      mouseField: false,
      pauseFreeze: false,
      coverFrameStyle: "liquid",
    };
    expect(cur.activePresetId).toBe("custom");
    expect(cur.backdrop).toBe("planet");
    expect(cur.planetThumb).toBe("comet");

    cur = saveMainPlayerCustomPreset(cur, "星际细雨", 1700000001000, {
      backgroundFlow: { speed: 1.5, colorMode: "vivid" },
    });
    expect(cur.customPresets).toHaveLength(1);
    const id = cur.customPresets[0].id;
    expect(cur.activePresetId).toBe(id);
    expect(cur.customPresets[0].extras?.density).toBe(115);
    expect(cur.customPresets[0].extras?.speed).toBe(140);
    expect(cur.customPresets[0].extras?.coverFrameStyle).toBe("liquid");
    expect(cur.customPresets[0].extras?.backgroundFlow?.colorMode).toBe("vivid");

    // 切换到另一内置套装并修改细项
    cur = applyMainPlayerBuiltinPreset(cur, "water");
    cur = { ...cur, density: 45, speed: 60, coverFrameStyle: "frosted", mouseField: true };
    expect(cur.backdrop).toBe("water");

    // 应用自定义套装应恢复槽位及 extras 参数
    cur = applyMainPlayerCustomPreset(cur, id);
    expect(cur.activePresetId).toBe(id);
    expect(cur.backdrop).toBe("planet");
    expect(cur.planetThumb).toBe("comet");
    expect(cur.density).toBe(115);
    expect(cur.speed).toBe(140);
    expect(cur.targetFps).toBe(90);
    expect(cur.backdropFps).toBe(60);
    expect(cur.progressFps).toBe(90);
    expect(cur.mouseField).toBe(false);
    expect(cur.pauseFreeze).toBe(false);
    expect(cur.coverFrameStyle).toBe("liquid");

    // 重命名
    cur = renameMainPlayerCustomPreset(cur, id, "深空彗星重命名");
    expect(cur.customPresets[0].name).toBe("深空彗星重命名");

    // 覆盖更新
    cur = patchMainPlayerSlots(cur, { planetThumb: "nebula" });
    cur = { ...cur, speed: 165 };
    cur = updateMainPlayerCustomPreset(cur, id, { backgroundDynamic: { mask: 45 } });
    expect(cur.activePresetId).toBe(id);
    expect(cur.customPresets[0].slots.planetThumb).toBe("nebula");
    expect(cur.customPresets[0].extras?.speed).toBe(165);
    expect(cur.customPresets[0].extras?.backgroundDynamic?.mask).toBe(45);

    // 删除
    cur = deleteMainPlayerCustomPreset(cur, id);
    expect(cur.customPresets).toHaveLength(0);
    expect(cur.activePresetId).toBe("custom");
  });

  it("caps custom main player presets at 12 without silently dropping existing items", () => {
    let cur = createDefaultMainPlayerThemeSetting();
    for (let i = 0; i < MAX_CUSTOM_MAIN_PLAYER_PRESETS + 2; i++) {
      cur = saveMainPlayerCustomPreset(cur, `播放器套装 ${i + 1}`, 1700000000000 + i);
    }
    expect(cur.customPresets).toHaveLength(MAX_CUSTOM_MAIN_PLAYER_PRESETS);
    expect(cur.customPresets[0].name).toBe("播放器套装 12");
    expect(cur.customPresets[MAX_CUSTOM_MAIN_PLAYER_PRESETS - 1].name).toBe("播放器套装 1");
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

    // 暗夜雨海参数也随自定义套装快照保存并恢复
    const savedRainySea = saveMainPlayerCustomPreset(clamped, "静谧垂直大暴雨", 1700000005000);
    const resetRainySea = applyMainPlayerBuiltinPreset(savedRainySea, "rainy-sea");
    expect(resetRainySea.rainySeaWindAngleDeg).toBe(28);
    const modified = {
      ...resetRainySea,
      rainySeaLightningEnabled: true,
      rainySeaWindEnabled: true,
      rainySeaWindAngleDeg: -15,
      rainySeaDropScale: 0.8,
      rainySeaForegroundRain: true,
    };
    const restoredRainySea = applyMainPlayerCustomPreset(
      modified,
      savedRainySea.customPresets[0].id
    );
    expect(restoredRainySea.rainySeaLightningEnabled).toBe(false);
    expect(restoredRainySea.rainySeaWindEnabled).toBe(false);
    expect(restoredRainySea.rainySeaWindAngleDeg).toBe(28);
    expect(restoredRainySea.rainySeaDropScale).toBe(2.0);
    expect(restoredRainySea.rainySeaForegroundRain).toBe(false);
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
