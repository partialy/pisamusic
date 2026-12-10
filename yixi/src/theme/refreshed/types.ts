export type RefreshedPresetId = "rainy" | "winter" | "water" | "planet";
export type RefreshedBackdropId = "rainy" | "winter" | "water" | "planet";
export type RefreshedWeatherEffect = "rain" | "snow" | "bubbles" | "stardust" | "none";
export type RefreshedProgressStyle = "rainy" | "winter" | "water" | "planet" | "classic";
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

export interface RefreshedBuiltinPreset extends RefreshedThemeSlots {
  id: RefreshedPresetId;
  name: string;
  description: string;
}

export interface CustomRefreshedPreset {
  id: string;
  name: string;
  slots: RefreshedThemeSlots;
  createdAt: number;
}

export interface RefreshedThemeSetting extends RefreshedThemeSlots {
  /** Built-in preset id ("rainy" | "winter" | "water" | "planet"), "custom:<id>", or "custom" when edited inline */
  activePresetId: string;
  /** Whether upper business workspace displays live weather particles */
  upperWeatherEnabled: boolean;
  /** Whether clicking the mini-player glass pane triggers ripples / shakes drops */
  barClickRipple: boolean;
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
  /** User-saved custom combinations */
  customPresets: CustomRefreshedPreset[];
}
