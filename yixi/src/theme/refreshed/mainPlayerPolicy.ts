import { normalizeHexColor } from "@/theme/gradientThemeAdapter";
import { normalizeTargetFps } from "./configPolicy";
import {
  createDefaultMainPlayerThemeSetting,
  getMainPlayerBuiltinPreset,
} from "./mainPlayerPresets";
import type {
  CustomMainPlayerPreset,
  MainPlayerAppearanceMode,
  MainPlayerBackdropId,
  MainPlayerPlanetThumbShape,
  MainPlayerPresetId,
  MainPlayerThemeSetting,
  MainPlayerThemeSlots,
} from "./mainPlayerTypes";
import type {
  RefreshedButtonMaterial,
  RefreshedProgressStyle,
  RefreshedWeatherEffect,
} from "./types";

const MAX_CUSTOM_PRESETS = 12;

const BACKDROPS = new Set<MainPlayerBackdropId>([
  "winter",
  "rainy",
  "water",
  "planet",
  "rainy-sea",
  "classic",
  "image",
]);
const PARTICLES = new Set<RefreshedWeatherEffect>([
  "snow",
  "rain",
  "bubbles",
  "stardust",
  "none",
]);
const PROGRESS_STYLES = new Set<RefreshedProgressStyle>([
  "winter",
  "rainy",
  "water",
  "planet",
  "classic",
]);
const PLANET_THUMBS = new Set<MainPlayerPlanetThumbShape>([
  "saturn",
  "moon",
  "sun",
  "star",
  "comet",
  "nebula",
]);
const BUTTON_MATERIALS = new Set<RefreshedButtonMaterial>([
  "frozen",
  "frosted",
  "liquid",
  "none",
]);

function normalizeSlots(
  input: Partial<MainPlayerThemeSlots> | null | undefined,
  fallback: MainPlayerThemeSlots
): MainPlayerThemeSlots {
  return {
    backdrop: BACKDROPS.has(input?.backdrop as MainPlayerBackdropId)
      ? (input!.backdrop as MainPlayerBackdropId)
      : fallback.backdrop,
    particles: PARTICLES.has(input?.particles as RefreshedWeatherEffect)
      ? (input!.particles as RefreshedWeatherEffect)
      : fallback.particles,
    progressStyle: PROGRESS_STYLES.has(input?.progressStyle as RefreshedProgressStyle)
      ? (input!.progressStyle as RefreshedProgressStyle)
      : fallback.progressStyle,
    planetThumb: PLANET_THUMBS.has(input?.planetThumb as MainPlayerPlanetThumbShape)
      ? (input!.planetThumb as MainPlayerPlanetThumbShape)
      : fallback.planetThumb,
    buttonMaterial: BUTTON_MATERIALS.has(input?.buttonMaterial as RefreshedButtonMaterial)
      ? (input!.buttonMaterial as RefreshedButtonMaterial)
      : fallback.buttonMaterial,
    tint: normalizeHexColor(input?.tint, fallback.tint),
  };
}

export function normalizeMainPlayerDensity(value: unknown, fallback = 85): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  return Math.max(20, Math.min(120, Math.round(value)));
}

export function normalizeMainPlayerSpeed(value: unknown, fallback = 100): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  return Math.max(30, Math.min(180, Math.round(value)));
}

export function normalizeRainySeaWindAngle(value: unknown, fallback = 10): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  return Math.max(-28, Math.min(28, Math.round(value)));
}

export function normalizeRainySeaDropScale(value: unknown, fallback = 1.0): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  const clamped = Math.max(0.5, Math.min(2.0, value));
  return Math.round(clamped * 20) / 20;
}

function normalizeCustomPresets(
  raw: unknown,
  fallbackSlots: MainPlayerThemeSlots
): CustomMainPlayerPreset[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: CustomMainPlayerPreset[] = [];
  for (const item of raw) {
    if (!item || typeof item !== "object") continue;
    const rec = item as Partial<CustomMainPlayerPreset>;
    const id = typeof rec.id === "string" && rec.id.trim() ? rec.id.trim() : "";
    if (!id || seen.has(id)) continue;
    seen.add(id);
    const name =
      typeof rec.name === "string" && rec.name.trim()
        ? rec.name.trim().slice(0, 32)
        : `主播放器搭配 ${out.length + 1}`;
    out.push({
      id,
      name,
      slots: normalizeSlots(rec.slots, fallbackSlots),
      createdAt:
        typeof rec.createdAt === "number" && Number.isFinite(rec.createdAt)
          ? rec.createdAt
          : 0,
    });
    if (out.length >= MAX_CUSTOM_PRESETS) break;
  }
  return out;
}

export function normalizeMainPlayerThemeSetting(
  input?: Partial<MainPlayerThemeSetting> | null
): MainPlayerThemeSetting {
  const defaults = createDefaultMainPlayerThemeSetting();
  if (!input || typeof input !== "object") return defaults;

  const mode: MainPlayerAppearanceMode =
    input.mode === "classic" ? "classic" : "refreshed";
  const slots = normalizeSlots(input, defaults);
  const customPresets = normalizeCustomPresets(input.customPresets, defaults);
  const rawActiveId =
    typeof input.activePresetId === "string" && input.activePresetId.trim()
      ? input.activePresetId.trim()
      : defaults.activePresetId;
  const activeValid =
    Boolean(getMainPlayerBuiltinPreset(rawActiveId)) ||
    rawActiveId === "custom" ||
    customPresets.some((item) => item.id === rawActiveId);

  return {
    mode,
    ...slots,
    activePresetId: activeValid ? rawActiveId : "custom",
    targetFps: normalizeTargetFps(input.targetFps, defaults.targetFps),
    backdropFps: normalizeTargetFps(input.backdropFps, defaults.backdropFps),
    progressFps: normalizeTargetFps(input.progressFps, defaults.progressFps),
    density: normalizeMainPlayerDensity(input.density, defaults.density),
    speed: normalizeMainPlayerSpeed(input.speed, defaults.speed),
    mouseField:
      typeof input.mouseField === "boolean" ? input.mouseField : defaults.mouseField,
    pauseFreeze:
      typeof input.pauseFreeze === "boolean" ? input.pauseFreeze : defaults.pauseFreeze,
    rainySeaLightningEnabled:
      typeof input.rainySeaLightningEnabled === "boolean"
        ? input.rainySeaLightningEnabled
        : defaults.rainySeaLightningEnabled,
    rainySeaWindEnabled:
      typeof input.rainySeaWindEnabled === "boolean"
        ? input.rainySeaWindEnabled
        : defaults.rainySeaWindEnabled,
    rainySeaWindAngleDeg: normalizeRainySeaWindAngle(
      input.rainySeaWindAngleDeg,
      defaults.rainySeaWindAngleDeg
    ),
    rainySeaDropScale: normalizeRainySeaDropScale(
      input.rainySeaDropScale,
      defaults.rainySeaDropScale
    ),
    rainySeaForegroundRain:
      typeof input.rainySeaForegroundRain === "boolean"
        ? input.rainySeaForegroundRain
        : defaults.rainySeaForegroundRain,
    coverFrameStyle: input.coverFrameStyle === "liquid" ? "liquid" : "frosted",
    customPresets,
  };
}

export function applyMainPlayerBuiltinPreset(
  current: MainPlayerThemeSetting,
  presetId: MainPlayerPresetId
): MainPlayerThemeSetting {
  const preset = getMainPlayerBuiltinPreset(presetId);
  if (!preset) return current;
  return {
    ...current,
    mode: "refreshed",
    activePresetId: preset.id,
    backdrop: preset.backdrop,
    particles: preset.particles,
    progressStyle: preset.progressStyle,
    planetThumb: preset.planetThumb,
    buttonMaterial: preset.buttonMaterial,
    tint: preset.tint,
  };
}

export function patchMainPlayerSlots(
  current: MainPlayerThemeSetting,
  patch: Partial<MainPlayerThemeSlots>
): MainPlayerThemeSetting {
  const nextSlots = normalizeSlots({ ...current, ...patch }, current);
  return {
    ...current,
    mode: "refreshed",
    ...nextSlots,
    activePresetId: "custom",
  };
}

export function saveMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  name?: string,
  nowMs = Date.now()
): MainPlayerThemeSetting {
  const bgNames: Record<MainPlayerBackdropId, string> = {
    winter: "冬雪",
    rainy: "雨窗",
    water: "深海",
    planet: "星轨",
    "rainy-sea": "雨海",
    classic: "流光",
    image: "图片",
  };
  const trimmed = typeof name === "string" ? name.trim().slice(0, 32) : "";
  const id = `custom:${nowMs}`;
  const label =
    trimmed || `搭配 #${current.customPresets.length + 1} · ${bgNames[current.backdrop]}`;
  const nextItem: CustomMainPlayerPreset = {
    id,
    name: label,
    slots: {
      backdrop: current.backdrop,
      particles: current.particles,
      progressStyle: current.progressStyle,
      planetThumb: current.planetThumb,
      buttonMaterial: current.buttonMaterial,
      tint: current.tint,
    },
    createdAt: nowMs,
  };
  return {
    ...current,
    mode: "refreshed",
    activePresetId: id,
    customPresets: [nextItem, ...current.customPresets].slice(0, MAX_CUSTOM_PRESETS),
  };
}

export function applyMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  presetId: string
): MainPlayerThemeSetting {
  const found = current.customPresets.find((item) => item.id === presetId);
  if (!found) return current;
  return {
    ...current,
    mode: "refreshed",
    ...found.slots,
    activePresetId: found.id,
  };
}

export function deleteMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  presetId: string
): MainPlayerThemeSetting {
  const nextList = current.customPresets.filter((item) => item.id !== presetId);
  return {
    ...current,
    activePresetId: current.activePresetId === presetId ? "custom" : current.activePresetId,
    customPresets: nextList,
  };
}
