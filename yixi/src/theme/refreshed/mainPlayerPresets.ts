import type { MainPlayerBuiltinPreset, MainPlayerPresetId, MainPlayerThemeSetting } from "./mainPlayerTypes";

export const MAX_CUSTOM_MAIN_PLAYER_PRESETS = 12;

export const MAIN_PLAYER_BUILTIN_PRESETS: readonly MainPlayerBuiltinPreset[] = [
  {
    id: "winter",
    name: "冬日落雪",
    description: "极光雪山 · 三层晶雪 · 冰冻结霜",
    backdrop: "winter",
    particles: "snow",
    progressStyle: "winter",
    planetThumb: "saturn",
    buttonMaterial: "frozen",
    tint: "#9dd4ff",
  },
  {
    id: "rainy",
    name: "听雨观窗",
    description: "夜景光斑 · 玻璃水珠 · 浪花轨 · 真磨砂",
    backdrop: "rainy",
    particles: "rain",
    progressStyle: "rainy",
    planetThumb: "saturn",
    buttonMaterial: "frosted",
    tint: "#7dd3fc",
  },
  {
    id: "rainy-sea",
    name: "暗夜雨海",
    description: "雷云闪电 · 透视暗海 · 三层景深雨幕与波纹",
    backdrop: "rainy-sea",
    particles: "none",
    progressStyle: "rainy",
    planetThumb: "saturn",
    buttonMaterial: "frosted",
    tint: "#8ec5ff",
  },
  {
    id: "water",
    name: "深海气泡",
    description: "焦散光束 · 虹彩气泡 · 真液态玻璃",
    backdrop: "water",
    particles: "bubbles",
    progressStyle: "water",
    planetThumb: "saturn",
    buttonMaterial: "liquid",
    tint: "#5ce1ff",
  },
  {
    id: "planet",
    name: "深空星轨",
    description: "星云流星 · 天体滑块 · 真液态玻璃",
    backdrop: "planet",
    particles: "stardust",
    progressStyle: "planet",
    planetThumb: "saturn",
    buttonMaterial: "liquid",
    tint: "#c4b5fd",
  },
  {
    id: "cover-flow",
    name: "封面流光",
    description: "封面取色流体 · 简洁进度条 · 轻开销",
    backdrop: "flow",
    particles: "none",
    progressStyle: "classic",
    planetThumb: "saturn",
    buttonMaterial: "frosted",
    tint: "#38bdf8",
  },
] as const;

export const MAIN_PLAYER_PLANET_THUMB_OPTIONS = [
  { label: "土星光环", value: "saturn" },
  { label: "新月弯钩", value: "moon" },
  { label: "耀日星芒", value: "sun" },
  { label: "四角星辰", value: "star" },
  { label: "彗星拖尾", value: "comet" },
  { label: "晶体星核", value: "nebula" },
] as const;

export const DEFAULT_MAIN_PLAYER_PRESET_ID: MainPlayerPresetId = "winter";

export function getMainPlayerBuiltinPreset(
  id: string | null | undefined
): MainPlayerBuiltinPreset | undefined {
  return MAIN_PLAYER_BUILTIN_PRESETS.find((item) => item.id === id);
}

export function createDefaultMainPlayerThemeSetting(): MainPlayerThemeSetting {
  const base =
    getMainPlayerBuiltinPreset(DEFAULT_MAIN_PLAYER_PRESET_ID) ?? MAIN_PLAYER_BUILTIN_PRESETS[0];
  return {
    mode: "refreshed",
    activePresetId: base.id,
    backdrop: base.backdrop,
    particles: base.particles,
    progressStyle: base.progressStyle,
    planetThumb: base.planetThumb,
    buttonMaterial: base.buttonMaterial,
    tint: base.tint,
    targetFps: 120,
    backdropFps: 30,
    progressFps: 60,
    density: 85,
    speed: 100,
    mouseField: true,
    pauseFreeze: true,
    rainySeaLightningEnabled: true,
    rainySeaWindEnabled: true,
    rainySeaWindAngleDeg: 10,
    rainySeaDropScale: 1.0,
    rainySeaForegroundRain: true,
    coverFrameStyle: "frosted",
    customPresets: [],
  };
}
