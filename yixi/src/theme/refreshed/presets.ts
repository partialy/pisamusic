import type {
  RefreshedBackdropId,
  RefreshedBuiltinPreset,
  RefreshedPresetId,
  RefreshedTargetFps,
  RefreshedThemeSetting,
} from "./types";

export const MAX_CUSTOM_WINDOW_PRESETS = 12;

export const REFRESHED_TARGET_FPS_OPTIONS: readonly RefreshedTargetFps[] = [
  120,
  90,
  60,
  30,
  20,
] as const;

export const REFRESHED_TINT_SWATCHES: readonly string[] = [
  "#93c5fd",
  "#38bdf8",
  "#22d3ee",
  "#a78bfa",
  "#f59e0b",
  "#f472b6",
  "#34d399",
] as const;

export const REFRESHED_BUILTIN_PRESETS: readonly RefreshedBuiltinPreset[] = [
  {
    id: "winter",
    name: "冬日落雪",
    description: "进度条积雪 · 玻璃自上结冻",
    backdrop: "winter",
    weatherEffect: "snow",
    progressStyle: "winter",
    barSurface: "frozen",
    barButtonMaterial: "frozen",
    tint: "#93c5fd",
  },
  {
    id: "rainy",
    name: "听雨观窗",
    description: "落雨砸条 · 玻璃渗水 · 浪花轨",
    backdrop: "rainy",
    weatherEffect: "rain",
    progressStyle: "rainy",
    barSurface: "frosted",
    barButtonMaterial: "frosted",
    tint: "#38bdf8",
  },
  {
    id: "water",
    name: "深海气泡",
    description: "全窗光束 · 虹彩气泡 · 液态玻璃",
    backdrop: "water",
    weatherEffect: "bubbles",
    progressStyle: "water",
    barSurface: "liquid",
    barButtonMaterial: "liquid",
    tint: "#22d3ee",
  },
  {
    id: "planet",
    name: "深空星轨",
    description: "全窗星云 · 星尘微芒 · 液态玻璃",
    backdrop: "planet",
    weatherEffect: "stardust",
    progressStyle: "planet",
    barSurface: "liquid",
    barButtonMaterial: "liquid",
    tint: "#a78bfa",
  },
  {
    id: "classic-color",
    name: "经典纯色",
    description: "浅色/深色渐变 · 零粒子轻开销",
    backdrop: "color",
    weatherEffect: "none",
    progressStyle: "classic",
    barSurface: "classic",
    barButtonMaterial: "none",
    tint: "#2897ff",
  },
  {
    id: "wallpaper",
    name: "壁纸通透",
    description: "自定义图片壁纸 · 通透毛玻璃",
    backdrop: "image",
    weatherEffect: "none",
    progressStyle: "classic",
    barSurface: "frosted",
    barButtonMaterial: "frosted",
    tint: "#38bdf8",
  },
] as const;

export function isWindowDynamicBackdrop(backdrop: RefreshedBackdropId): boolean {
  return (
    backdrop === "rainy" ||
    backdrop === "winter" ||
    backdrop === "water" ||
    backdrop === "planet"
  );
}

export function getRefreshedBuiltinPreset(
  id: string | null | undefined
): RefreshedBuiltinPreset | undefined {
  return REFRESHED_BUILTIN_PRESETS.find((item) => item.id === id);
}

export const DEFAULT_REFRESHED_PRESET_ID: RefreshedPresetId = "winter";
export const REFRESHED_DEFAULT_MIGRATION_VERSION = 1;

export function createDefaultRefreshedSetting(): RefreshedThemeSetting {
  const base =
    getRefreshedBuiltinPreset(DEFAULT_REFRESHED_PRESET_ID) ?? REFRESHED_BUILTIN_PRESETS[0];
  return {
    activePresetId: base.id,
    backdrop: base.backdrop,
    weatherEffect: base.weatherEffect,
    progressStyle: base.progressStyle,
    barSurface: base.barSurface,
    barButtonMaterial: base.barButtonMaterial,
    tint: base.tint,
    upperWeatherEnabled: true,
    pauseFreeze: true,
    density: 85,
    targetFps: 120,
    backdropFps: 30,
    barFxFps: 60,
    imageMask: 32,
    customPresets: [],
  };
}
