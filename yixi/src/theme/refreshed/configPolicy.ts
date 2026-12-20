import { normalizeHexColor } from "@/theme/gradientThemeAdapter";
import type { BackgroundMode } from "@/theme/types";
import {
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
} from "./types";

const MAX_CUSTOM_PRESETS = 12;
const MIN_DENSITY = 25;
const MAX_DENSITY = 125;

const BACKDROPS = new Set<RefreshedBackdropId>(["rainy", "winter", "water", "planet", "image"]);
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
    list.push({
      id,
      name,
      slots: normalizeSlots(rec.slots, fallbackSlots),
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

export function saveCustomPresetToSetting(
  current: RefreshedThemeSetting,
  name?: string,
  nowMs = Date.now()
): RefreshedThemeSetting {
  const backdropLabels: Record<RefreshedBackdropId, string> = {
    rainy: "听雨",
    winter: "冬雪",
    water: "深海",
    planet: "星轨",
    image: "图片",
  };
  const trimmed = typeof name === "string" ? name.trim().slice(0, 32) : "";
  const id = `custom:${nowMs}`;
  const label =
    trimmed || `搭配 #${current.customPresets.length + 1} · ${backdropLabels[current.backdrop]}`;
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
    createdAt: nowMs,
  };
  return {
    ...current,
    activePresetId: id,
    customPresets: [nextItem, ...current.customPresets].slice(0, MAX_CUSTOM_PRESETS),
  };
}

export function applyCustomPresetToSetting(
  current: RefreshedThemeSetting,
  presetId: string
): RefreshedThemeSetting {
  const found = current.customPresets.find((item) => item.id === presetId);
  if (!found) return current;
  return {
    ...current,
    ...found.slots,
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
