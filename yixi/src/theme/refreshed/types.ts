import type { GradientDirection } from "@/theme/types";

export type RefreshedPresetId =
  | "winter"
  | "rainy"
  | "water"
  | "planet"
  | "classic-color"
  | "wallpaper";
export type RefreshedBackdropId =
  | "color"
  | "image"
  | "rainy"
  | "winter"
  | "water"
  | "planet";
export type RefreshedWeatherEffect = "rain" | "snow" | "bubbles" | "stardust" | "none";
export type RefreshedProgressStyle =
  | "rainy"
  | "winter"
  | "water"
  | "planet"
  | "classic"
  | "colorful";
export type RefreshedGlassMaterial = "frosted" | "liquid" | "frozen" | "classic";
export type RefreshedButtonMaterial = "frosted" | "liquid" | "frozen" | "none";
export type RefreshedTargetFps = 120 | 90 | 60 | 30 | 20;

export interface RefreshedThemeSlots {
  backdrop: RefreshedBackdropId;
  weatherEffect: RefreshedWeatherEffect;
  progressStyle: RefreshedProgressStyle;
  barSurface: RefreshedGlassMaterial;
  barButtonMaterial: RefreshedButtonMaterial;
  tint: string;
}

/** 窗口自定义套装附带的细项参数快照（可选，向后兼容旧版仅保存 slots 的记录） */
export interface WindowThemePresetExtras {
  mode?: "light" | "dark" | "system";
  accentColor?: string;
  followSongAccent?: boolean;
  colorfulProgressColors?: string[];
  autoBackground?: boolean;
  gradientDirection?: GradientDirection;
  gradientColors?: string[];
  backgroundImage?: string;
  backgroundBlur?: number;
  backgroundBrightness?: number;
  imageMask?: number;
  upperWeatherEnabled?: boolean;
  pauseFreeze?: boolean;
  density?: number;
  targetFps?: RefreshedTargetFps;
  backdropFps?: RefreshedTargetFps;
  barFxFps?: RefreshedTargetFps;
}

export interface RefreshedBuiltinPreset extends RefreshedThemeSlots {
  id: RefreshedPresetId;
  name: string;
  description: string;
}

export interface CustomRefreshedPreset {
  id: string;
  name: string;
  slots: RefreshedThemeSlots;
  extras?: WindowThemePresetExtras;
  createdAt: number;
}

export interface RefreshedThemeSetting extends RefreshedThemeSlots {
  /** Built-in preset id, "custom:<id>", or "custom" when edited inline */
  activePresetId: string;
  /** Whether upper business workspace displays live weather particles */
  upperWeatherEnabled: boolean;
  /** Freeze motion when playback is paused */
  pauseFreeze: boolean;
  /** Particle density percentage (25..125) */
  density: number;
  /** Weather & upper particle target FPS cap (default 120) */
  targetFps: RefreshedTargetFps;
  /** Full-window ambient backdrop FPS cap (default 30) */
  backdropFps: RefreshedTargetFps;
  /** Mini-bar frost/seepage & progress bar FPS cap (default 60) */
  barFxFps: RefreshedTargetFps;
  /** 图片背景下的深色遮罩强度（0..80，默认 32），保障暗色焕新白字与粒子清晰度 */
  imageMask: number;
  /** User-saved custom combinations (max 12) */
  customPresets: CustomRefreshedPreset[];
}
