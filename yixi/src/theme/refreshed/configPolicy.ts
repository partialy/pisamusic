import {
  isGradientDirection,
  normalizeGradientColors,
  normalizeHexColor,
} from "@/theme/gradientThemeAdapter";
import type { BackgroundMode } from "@/theme/types";
import {
  MAX_CUSTOM_WINDOW_PRESETS,
  REFRESHED_DEFAULT_MIGRATION_VERSION,
  REFRESHED_TARGET_FPS_OPTIONS,
  createDefaultRefreshedSetting,
  getRefreshedBuiltinPreset,
} from "./presets";
import type {
  CustomRefreshedPreset,
  RefreshedBackdropId,
  RefreshedButtonMaterial,
  RefreshedGlassMaterial,
  RefreshedPresetId,
  RefreshedProgressStyle,
  RefreshedTargetFps,
  RefreshedThemeSetting,
  RefreshedThemeSlots,
  RefreshedWeatherEffect,
  WindowThemePresetExtras,
} from "./types";

const MAX_CUSTOM_PRESETS = MAX_CUSTOM_WINDOW_PRESETS;
const MIN_DENSITY = 25;
const MAX_DENSITY = 125;

const BACKDROPS = new Set<RefreshedBackdropId>([
  "color",
  "image",
  "rainy",
  "winter",
  "water",
  "planet",
]);
const WEATHER_EFFECTS = new Set<RefreshedWeatherEffect>([
  "rain",
  "snow",
  "bubbles",
  "stardust",
  "none",
]);
const PROGRESS_STYLES = new Set<RefreshedProgressStyle>([
  "rainy",
  "winter",
  "water",
  "planet",
  "classic",
  "colorful",
]);
const GLASS_MATERIALS = new Set<RefreshedGlassMaterial>([
  "frosted",
  "liquid",
  "frozen",
  "classic",
]);
const BUTTON_MATERIALS = new Set<RefreshedButtonMaterial>([
  "frosted",
  "liquid",
  "frozen",
  "none",
]);

function normalizeSlots(
  input: Partial<RefreshedThemeSlots> | null | undefined,
  fallback: RefreshedThemeSlots
): RefreshedThemeSlots {
  const backdrop = BACKDROPS.has(input?.backdrop as RefreshedBackdropId)
    ? (input!.backdrop as RefreshedBackdropId)
    : fallback.backdrop;
  const weatherEffect = WEATHER_EFFECTS.has(input?.weatherEffect as RefreshedWeatherEffect)
    ? (input!.weatherEffect as RefreshedWeatherEffect)
    : fallback.weatherEffect;
  const progressStyle = PROGRESS_STYLES.has(input?.progressStyle as RefreshedProgressStyle)
    ? (input!.progressStyle as RefreshedProgressStyle)
    : fallback.progressStyle;
  const barSurface = GLASS_MATERIALS.has(input?.barSurface as RefreshedGlassMaterial)
    ? (input!.barSurface as RefreshedGlassMaterial)
    : fallback.barSurface;
  const barButtonMaterial = BUTTON_MATERIALS.has(
    input?.barButtonMaterial as RefreshedButtonMaterial
  )
    ? (input!.barButtonMaterial as RefreshedButtonMaterial)
    : fallback.barButtonMaterial;
  const tint = normalizeHexColor(input?.tint, fallback.tint);

  return {
    backdrop,
    weatherEffect,
    progressStyle,
    barSurface,
    barButtonMaterial,
    tint,
  };
}

export function normalizeTargetFps(value: unknown, fallback: RefreshedTargetFps = 120): RefreshedTargetFps {
  const num = Number(value);
  if (REFRESHED_TARGET_FPS_OPTIONS.includes(num as RefreshedTargetFps)) {
    return num as RefreshedTargetFps;
  }
  return fallback;
}

export function normalizeDensity(value: unknown, fallback = 85): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  return Math.max(MIN_DENSITY, Math.min(MAX_DENSITY, Math.round(value)));
}

export function normalizeImageMask(value: unknown, fallback = 32): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  return Math.max(0, Math.min(80, Math.round(value)));
}

function normalizeWindowExtras(raw: unknown): WindowThemePresetExtras | undefined {
  if (!raw || typeof raw !== "object") return undefined;
  const rec = raw as Partial<WindowThemePresetExtras>;
  const out: WindowThemePresetExtras = {};
  if (rec.mode === "light" || rec.mode === "dark" || rec.mode === "system") {
    out.mode = rec.mode;
  }
  if (typeof rec.accentColor === "string" && rec.accentColor.trim()) {
    out.accentColor = normalizeHexColor(rec.accentColor, "#2897ff");
  }
  if (typeof rec.followSongAccent === "boolean") {
    out.followSongAccent = rec.followSongAccent;
  }
  if (Array.isArray(rec.colorfulProgressColors) && rec.colorfulProgressColors.length >= 3) {
    out.colorfulProgressColors = rec.colorfulProgressColors
      .slice(0, 3)
      .map((c) => normalizeHexColor(c, "#38bdf8"));
  }
  if (typeof rec.autoBackground === "boolean") {
    out.autoBackground = rec.autoBackground;
  }
  if (isGradientDirection(rec.gradientDirection)) {
    out.gradientDirection = rec.gradientDirection;
  }
  if (Array.isArray(rec.gradientColors) && rec.gradientColors.length >= 2) {
    out.gradientColors = normalizeGradientColors(rec.gradientColors);
  }
  if (typeof rec.backgroundImage === "string" && rec.backgroundImage) {
    out.backgroundImage = rec.backgroundImage;
  }
  if (typeof rec.backgroundBlur === "number" && Number.isFinite(rec.backgroundBlur)) {
    out.backgroundBlur = Math.max(0, Math.min(100, Math.round(rec.backgroundBlur)));
  }
  if (typeof rec.backgroundBrightness === "number" && Number.isFinite(rec.backgroundBrightness)) {
    out.backgroundBrightness = Math.max(0, Math.min(100, Math.round(rec.backgroundBrightness)));
  }
  if (typeof rec.imageMask === "number" && Number.isFinite(rec.imageMask)) {
    out.imageMask = normalizeImageMask(rec.imageMask);
  }
  if (typeof rec.upperWeatherEnabled === "boolean") {
    out.upperWeatherEnabled = rec.upperWeatherEnabled;
  }
  if (typeof rec.pauseFreeze === "boolean") {
    out.pauseFreeze = rec.pauseFreeze;
  }
  if (typeof rec.density === "number" && Number.isFinite(rec.density)) {
    out.density = normalizeDensity(rec.density);
  }
  if (rec.targetFps !== undefined) {
    out.targetFps = normalizeTargetFps(rec.targetFps);
  }
  if (rec.backdropFps !== undefined) {
    out.backdropFps = normalizeTargetFps(rec.backdropFps, 30);
  }
  if (rec.barFxFps !== undefined) {
    out.barFxFps = normalizeTargetFps(rec.barFxFps, 60);
  }
  return Object.keys(out).length > 0 ? out : undefined;
}

function normalizeCustomPresets(
  raw: unknown,
  fallbackSlots: RefreshedThemeSlots
): CustomRefreshedPreset[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const list: CustomRefreshedPreset[] = [];
  for (const item of raw) {
    if (!item || typeof item !== "object") continue;
    const rec = item as Partial<CustomRefreshedPreset>;
    const id = typeof rec.id === "string" && rec.id.trim() ? rec.id.trim() : "";
    if (!id || seen.has(id)) continue;
    seen.add(id);
    const name =
      typeof rec.name === "string" && rec.name.trim()
        ? rec.name.trim().slice(0, 32)
        : `自定义搭配 ${list.length + 1}`;
    const extras = normalizeWindowExtras(rec.extras);
    list.push({
      id,
      name,
      slots: normalizeSlots(rec.slots, fallbackSlots),
      ...(extras ? { extras } : {}),
      createdAt:
        typeof rec.createdAt === "number" && Number.isFinite(rec.createdAt)
          ? rec.createdAt
          : 0,
    });
    if (list.length >= MAX_CUSTOM_PRESETS) break;
  }
  return list;
}

export function normalizeRefreshedSetting(
  input?: Partial<RefreshedThemeSetting> | null
): RefreshedThemeSetting {
  const defaults = createDefaultRefreshedSetting();
  if (!input || typeof input !== "object") return defaults;

  const slots = normalizeSlots(input, defaults);
  const customPresets = normalizeCustomPresets(input.customPresets, defaults);
  const rawActiveId =
    typeof input.activePresetId === "string" && input.activePresetId.trim()
      ? input.activePresetId.trim()
      : defaults.activePresetId;
  const activeValid =
    Boolean(getRefreshedBuiltinPreset(rawActiveId)) ||
    rawActiveId === "custom" ||
    customPresets.some((item) => item.id === rawActiveId);

  return {
    ...slots,
    activePresetId: activeValid ? rawActiveId : "custom",
    upperWeatherEnabled:
      typeof input.upperWeatherEnabled === "boolean"
        ? input.upperWeatherEnabled
        : defaults.upperWeatherEnabled,
    pauseFreeze:
      typeof input.pauseFreeze === "boolean" ? input.pauseFreeze : defaults.pauseFreeze,
    density: normalizeDensity(input.density, defaults.density),
    targetFps: normalizeTargetFps(input.targetFps, defaults.targetFps),
    backdropFps: normalizeTargetFps(input.backdropFps, defaults.backdropFps),
    barFxFps: normalizeTargetFps(input.barFxFps, defaults.barFxFps),
    imageMask: normalizeImageMask(input.imageMask, defaults.imageMask),
    customPresets,
  };
}

export function applyBuiltinPresetToSetting(
  current: RefreshedThemeSetting,
  presetId: RefreshedPresetId
): RefreshedThemeSetting {
  const preset = getRefreshedBuiltinPreset(presetId);
  if (!preset) return current;
  return {
    ...current,
    activePresetId: preset.id,
    backdrop: preset.backdrop,
    weatherEffect: preset.weatherEffect,
    progressStyle: preset.progressStyle,
    barSurface: preset.barSurface,
    barButtonMaterial: preset.barButtonMaterial,
    tint: preset.tint,
  };
}

export function patchRefreshedSlots(
  current: RefreshedThemeSetting,
  patch: Partial<RefreshedThemeSlots>
): RefreshedThemeSetting {
  const nextSlots = normalizeSlots({ ...current, ...patch }, current);
  return {
    ...current,
    ...nextSlots,
    activePresetId: "custom",
  };
}

export function buildWindowBackdropLabel(backdrop: RefreshedBackdropId): string {
  const backdropLabels: Record<RefreshedBackdropId, string> = {
    color: "纯色",
    image: "图片",
    rainy: "听雨",
    winter: "冬雪",
    water: "深海",
    planet: "星轨",
  };
  return backdropLabels[backdrop] ?? "搭配";
}

function captureWindowInternalExtras(
  current: RefreshedThemeSetting,
  extraInput?: WindowThemePresetExtras
): WindowThemePresetExtras {
  const base: WindowThemePresetExtras = {
    imageMask: current.imageMask,
    upperWeatherEnabled: current.upperWeatherEnabled,
    pauseFreeze: current.pauseFreeze,
    density: current.density,
    targetFps: current.targetFps,
    backdropFps: current.backdropFps,
    barFxFps: current.barFxFps,
    ...(extraInput ?? {}),
  };
  return normalizeWindowExtras(base) ?? base;
}

export function saveCustomPresetToSetting(
  current: RefreshedThemeSetting,
  name?: string,
  nowMs = Date.now(),
  extraInput?: WindowThemePresetExtras
): RefreshedThemeSetting {
  if (current.customPresets.length >= MAX_CUSTOM_PRESETS) {
    return current;
  }
  const trimmed = typeof name === "string" ? name.trim().slice(0, 32) : "";
  const id = `custom:${nowMs}`;
  const label =
    trimmed || `搭配 #${current.customPresets.length + 1} · ${buildWindowBackdropLabel(current.backdrop)}`;
  const nextItem: CustomRefreshedPreset = {
    id,
    name: label,
    slots: {
      backdrop: current.backdrop,
      weatherEffect: current.weatherEffect,
      progressStyle: current.progressStyle,
      barSurface: current.barSurface,
      barButtonMaterial: current.barButtonMaterial,
      tint: current.tint,
    },
    extras: captureWindowInternalExtras(current, extraInput),
    createdAt: nowMs,
  };
  return {
    ...current,
    activePresetId: id,
    customPresets: [nextItem, ...current.customPresets].slice(0, MAX_CUSTOM_PRESETS),
  };
}

export function updateCustomPresetInSetting(
  current: RefreshedThemeSetting,
  presetId: string,
  extraInput?: WindowThemePresetExtras
): RefreshedThemeSetting {
  const idx = current.customPresets.findIndex((item) => item.id === presetId);
  if (idx < 0) return current;
  const target = current.customPresets[idx];
  const updated: CustomRefreshedPreset = {
    ...target,
    slots: {
      backdrop: current.backdrop,
      weatherEffect: current.weatherEffect,
      progressStyle: current.progressStyle,
      barSurface: current.barSurface,
      barButtonMaterial: current.barButtonMaterial,
      tint: current.tint,
    },
    extras: captureWindowInternalExtras(current, extraInput),
  };
  const nextList = [...current.customPresets];
  nextList[idx] = updated;
  return {
    ...current,
    activePresetId: presetId,
    customPresets: nextList,
  };
}

export function renameCustomPresetInSetting(
  current: RefreshedThemeSetting,
  presetId: string,
  nextName: string
): RefreshedThemeSetting {
  const trimmed = typeof nextName === "string" ? nextName.trim().slice(0, 32) : "";
  if (!trimmed) return current;
  const idx = current.customPresets.findIndex((item) => item.id === presetId);
  if (idx < 0) return current;
  const nextList = [...current.customPresets];
  nextList[idx] = { ...nextList[idx], name: trimmed };
  return {
    ...current,
    customPresets: nextList,
  };
}

export function applyCustomPresetToSetting(
  current: RefreshedThemeSetting,
  presetId: string
): RefreshedThemeSetting {
  const found = current.customPresets.find((item) => item.id === presetId);
  if (!found) return current;
  const ex = found.extras;
  return {
    ...current,
    ...found.slots,
    ...(ex?.imageMask !== undefined ? { imageMask: normalizeImageMask(ex.imageMask, current.imageMask) } : {}),
    ...(typeof ex?.upperWeatherEnabled === "boolean" ? { upperWeatherEnabled: ex.upperWeatherEnabled } : {}),
    ...(typeof ex?.pauseFreeze === "boolean" ? { pauseFreeze: ex.pauseFreeze } : {}),
    ...(ex?.density !== undefined ? { density: normalizeDensity(ex.density, current.density) } : {}),
    ...(ex?.targetFps !== undefined ? { targetFps: normalizeTargetFps(ex.targetFps, current.targetFps) } : {}),
    ...(ex?.backdropFps !== undefined ? { backdropFps: normalizeTargetFps(ex.backdropFps, current.backdropFps) } : {}),
    ...(ex?.barFxFps !== undefined ? { barFxFps: normalizeTargetFps(ex.barFxFps, current.barFxFps) } : {}),
    activePresetId: found.id,
  };
}

export function deleteCustomPresetFromSetting(
  current: RefreshedThemeSetting,
  presetId: string
): RefreshedThemeSetting {
  const nextList = current.customPresets.filter((item) => item.id !== presetId);
  return {
    ...current,
    activePresetId: current.activePresetId === presetId ? "custom" : current.activePresetId,
    customPresets: nextList,
  };
}

export interface RefreshedMigrationResolution {
  backgroundMode: BackgroundMode;
  refreshed: RefreshedThemeSetting;
  migrationVersion: number;
  didMigrate: boolean;
}

/**
 * 新版本全体一次性焕新默认迁移策略：
 * - 新装或旧版本首次升级（refreshedDefaultMigrationVersion < 1）：一次性切入「焕新」模式并默认使用「冬日落雪」；
 * - 已完成该次迁移（>= 1）后，完全尊重用户自行切回颜色/图片或自定义焕新配置，不再覆盖。
 */
export function resolveOneTimeRefreshedDefaultMigration(input?: {
  backgroundMode?: BackgroundMode | null;
  refreshed?: Partial<RefreshedThemeSetting> | null;
  refreshedDefaultMigrationVersion?: number | null;
} | null): RefreshedMigrationResolution {
  const savedVersion =
    typeof input?.refreshedDefaultMigrationVersion === "number" &&
    Number.isFinite(input.refreshedDefaultMigrationVersion)
      ? input.refreshedDefaultMigrationVersion
      : 0;

  if (savedVersion < REFRESHED_DEFAULT_MIGRATION_VERSION) {
    const existingCustomPresets = normalizeRefreshedSetting(input?.refreshed).customPresets;
    const defaultWinter = createDefaultRefreshedSetting();
    return {
      backgroundMode: "refreshed",
      refreshed: {
        ...defaultWinter,
        customPresets: existingCustomPresets,
      },
      migrationVersion: REFRESHED_DEFAULT_MIGRATION_VERSION,
      didMigrate: true,
    };
  }

  const backgroundMode: BackgroundMode =
    input?.backgroundMode === "image"
      ? "image"
      : input?.backgroundMode === "refreshed"
        ? "refreshed"
        : "color";

  return {
    backgroundMode,
    refreshed: normalizeRefreshedSetting(input?.refreshed),
    migrationVersion: savedVersion,
    didMigrate: false,
  };
}
