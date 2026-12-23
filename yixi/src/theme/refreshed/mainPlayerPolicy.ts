import { normalizeHexColor } from "@/theme/gradientThemeAdapter";
import { normalizeTargetFps } from "./configPolicy";
import {
  MAX_CUSTOM_MAIN_PLAYER_PRESETS,
  createDefaultMainPlayerThemeSetting,
  getMainPlayerBuiltinPreset,
} from "./mainPlayerPresets";
import type {
  CustomMainPlayerPreset,
  MainPlayerAppearanceMode,
  MainPlayerBackdropId,
  MainPlayerPlanetThumbShape,
  MainPlayerPresetExtras,
  MainPlayerPresetId,
  MainPlayerProgressStyle,
  MainPlayerThemeSetting,
  MainPlayerThemeSlots,
} from "./mainPlayerTypes";
import type {
  RefreshedButtonMaterial,
  RefreshedWeatherEffect,
} from "./types";

const MAX_CUSTOM_PRESETS = MAX_CUSTOM_MAIN_PLAYER_PRESETS;

const BACKDROPS = new Set<MainPlayerBackdropId>([
  "winter",
  "rainy",
  "water",
  "planet",
  "rainy-sea",
  "flow",
  "dynamic",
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
const PROGRESS_STYLES = new Set<MainPlayerProgressStyle>([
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

function normalizeBackdropId(
  raw: unknown,
  fallback: MainPlayerBackdropId
): MainPlayerBackdropId {
  if (raw === "classic") return "flow";
  if (BACKDROPS.has(raw as MainPlayerBackdropId)) {
    return raw as MainPlayerBackdropId;
  }
  return fallback === "classic" ? "flow" : fallback;
}

function normalizeSlots(
  input: Partial<MainPlayerThemeSlots> | null | undefined,
  fallback: MainPlayerThemeSlots
): MainPlayerThemeSlots {
  return {
    backdrop: normalizeBackdropId(input?.backdrop, fallback.backdrop),
    particles: PARTICLES.has(input?.particles as RefreshedWeatherEffect)
      ? (input!.particles as RefreshedWeatherEffect)
      : fallback.particles,
    progressStyle: PROGRESS_STYLES.has(input?.progressStyle as MainPlayerProgressStyle)
      ? (input!.progressStyle as MainPlayerProgressStyle)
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

function normalizeMainPlayerExtras(raw: unknown): MainPlayerPresetExtras | undefined {
  if (!raw || typeof raw !== "object") return undefined;
  const rec = raw as Partial<MainPlayerPresetExtras>;
  const out: MainPlayerPresetExtras = {};
  if (rec.targetFps !== undefined) out.targetFps = normalizeTargetFps(rec.targetFps, 120);
  if (rec.backdropFps !== undefined) out.backdropFps = normalizeTargetFps(rec.backdropFps, 30);
  if (rec.progressFps !== undefined) out.progressFps = normalizeTargetFps(rec.progressFps, 60);
  if (typeof rec.density === "number" && Number.isFinite(rec.density)) {
    out.density = normalizeMainPlayerDensity(rec.density);
  }
  if (typeof rec.speed === "number" && Number.isFinite(rec.speed)) {
    out.speed = normalizeMainPlayerSpeed(rec.speed);
  }
  if (typeof rec.mouseField === "boolean") out.mouseField = rec.mouseField;
  if (typeof rec.pauseFreeze === "boolean") out.pauseFreeze = rec.pauseFreeze;
  if (typeof rec.rainySeaLightningEnabled === "boolean") {
    out.rainySeaLightningEnabled = rec.rainySeaLightningEnabled;
  }
  if (typeof rec.rainySeaWindEnabled === "boolean") {
    out.rainySeaWindEnabled = rec.rainySeaWindEnabled;
  }
  if (typeof rec.rainySeaWindAngleDeg === "number" && Number.isFinite(rec.rainySeaWindAngleDeg)) {
    out.rainySeaWindAngleDeg = normalizeRainySeaWindAngle(rec.rainySeaWindAngleDeg);
  }
  if (typeof rec.rainySeaDropScale === "number" && Number.isFinite(rec.rainySeaDropScale)) {
    out.rainySeaDropScale = normalizeRainySeaDropScale(rec.rainySeaDropScale);
  }
  if (typeof rec.rainySeaForegroundRain === "boolean") {
    out.rainySeaForegroundRain = rec.rainySeaForegroundRain;
  }
  if (rec.coverFrameStyle === "liquid" || rec.coverFrameStyle === "frosted") {
    out.coverFrameStyle = rec.coverFrameStyle;
  }
  if (rec.backgroundImage && typeof rec.backgroundImage === "object") {
    out.backgroundImage = { ...rec.backgroundImage };
  }
  if (rec.backgroundFlow && typeof rec.backgroundFlow === "object") {
    out.backgroundFlow = { ...rec.backgroundFlow };
  }
  if (rec.backgroundDynamic && typeof rec.backgroundDynamic === "object") {
    out.backgroundDynamic = { ...rec.backgroundDynamic };
  }
  return Object.keys(out).length > 0 ? out : undefined;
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
    const extras = normalizeMainPlayerExtras(rec.extras);
    out.push({
      id,
      name,
      slots: normalizeSlots(rec.slots, fallbackSlots),
      ...(extras ? { extras } : {}),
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

export function buildMainPlayerBackdropLabel(backdrop: MainPlayerBackdropId): string {
  const bgNames: Record<MainPlayerBackdropId, string> = {
    winter: "冬雪",
    rainy: "雨窗",
    water: "深海",
    planet: "星轨",
    "rainy-sea": "雨海",
    flow: "流光",
    dynamic: "动态",
    classic: "流光",
    image: "图片",
  };
  return bgNames[backdrop] ?? "搭配";
}

function captureMainPlayerExtras(
  current: MainPlayerThemeSetting,
  extraInput?: MainPlayerPresetExtras
): MainPlayerPresetExtras {
  const base: MainPlayerPresetExtras = {
    targetFps: current.targetFps,
    backdropFps: current.backdropFps,
    progressFps: current.progressFps,
    density: current.density,
    speed: current.speed,
    mouseField: current.mouseField,
    pauseFreeze: current.pauseFreeze,
    rainySeaLightningEnabled: current.rainySeaLightningEnabled,
    rainySeaWindEnabled: current.rainySeaWindEnabled,
    rainySeaWindAngleDeg: current.rainySeaWindAngleDeg,
    rainySeaDropScale: current.rainySeaDropScale,
    rainySeaForegroundRain: current.rainySeaForegroundRain,
    coverFrameStyle: current.coverFrameStyle,
    ...(extraInput ?? {}),
  };
  return normalizeMainPlayerExtras(base) ?? base;
}

export function saveMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  name?: string,
  nowMs = Date.now(),
  extraInput?: MainPlayerPresetExtras
): MainPlayerThemeSetting {
  if (current.customPresets.length >= MAX_CUSTOM_PRESETS) {
    return current;
  }
  const trimmed = typeof name === "string" ? name.trim().slice(0, 32) : "";
  const id = `custom:${nowMs}`;
  const label =
    trimmed || `搭配 #${current.customPresets.length + 1} · ${buildMainPlayerBackdropLabel(current.backdrop)}`;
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
    extras: captureMainPlayerExtras(current, extraInput),
    createdAt: nowMs,
  };
  return {
    ...current,
    mode: "refreshed",
    activePresetId: id,
    customPresets: [nextItem, ...current.customPresets].slice(0, MAX_CUSTOM_PRESETS),
  };
}

export function updateMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  presetId: string,
  extraInput?: MainPlayerPresetExtras
): MainPlayerThemeSetting {
  const idx = current.customPresets.findIndex((item) => item.id === presetId);
  if (idx < 0) return current;
  const target = current.customPresets[idx];
  const nextList = [...current.customPresets];
  nextList[idx] = {
    ...target,
    slots: {
      backdrop: current.backdrop,
      particles: current.particles,
      progressStyle: current.progressStyle,
      planetThumb: current.planetThumb,
      buttonMaterial: current.buttonMaterial,
      tint: current.tint,
    },
    extras: captureMainPlayerExtras(current, extraInput),
  };
  return {
    ...current,
    mode: "refreshed",
    activePresetId: presetId,
    customPresets: nextList,
  };
}

export function renameMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  presetId: string,
  nextName: string
): MainPlayerThemeSetting {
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

export function applyMainPlayerCustomPreset(
  current: MainPlayerThemeSetting,
  presetId: string
): MainPlayerThemeSetting {
  const found = current.customPresets.find((item) => item.id === presetId);
  if (!found) return current;
  const ex = found.extras;
  return {
    ...current,
    mode: "refreshed",
    ...found.slots,
    ...(ex?.targetFps !== undefined ? { targetFps: normalizeTargetFps(ex.targetFps, current.targetFps) } : {}),
    ...(ex?.backdropFps !== undefined ? { backdropFps: normalizeTargetFps(ex.backdropFps, current.backdropFps) } : {}),
    ...(ex?.progressFps !== undefined ? { progressFps: normalizeTargetFps(ex.progressFps, current.progressFps) } : {}),
    ...(ex?.density !== undefined ? { density: normalizeMainPlayerDensity(ex.density, current.density) } : {}),
    ...(ex?.speed !== undefined ? { speed: normalizeMainPlayerSpeed(ex.speed, current.speed) } : {}),
    ...(typeof ex?.mouseField === "boolean" ? { mouseField: ex.mouseField } : {}),
    ...(typeof ex?.pauseFreeze === "boolean" ? { pauseFreeze: ex.pauseFreeze } : {}),
    ...(typeof ex?.rainySeaLightningEnabled === "boolean"
      ? { rainySeaLightningEnabled: ex.rainySeaLightningEnabled }
      : {}),
    ...(typeof ex?.rainySeaWindEnabled === "boolean"
      ? { rainySeaWindEnabled: ex.rainySeaWindEnabled }
      : {}),
    ...(ex?.rainySeaWindAngleDeg !== undefined
      ? { rainySeaWindAngleDeg: normalizeRainySeaWindAngle(ex.rainySeaWindAngleDeg, current.rainySeaWindAngleDeg) }
      : {}),
    ...(ex?.rainySeaDropScale !== undefined
      ? { rainySeaDropScale: normalizeRainySeaDropScale(ex.rainySeaDropScale, current.rainySeaDropScale) }
      : {}),
    ...(typeof ex?.rainySeaForegroundRain === "boolean"
      ? { rainySeaForegroundRain: ex.rainySeaForegroundRain }
      : {}),
    ...(ex?.coverFrameStyle === "liquid" || ex?.coverFrameStyle === "frosted"
      ? { coverFrameStyle: ex.coverFrameStyle }
      : {}),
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
