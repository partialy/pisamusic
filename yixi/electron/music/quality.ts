import type { MusicSource } from "./types";
import type { BootstrapConfigLike } from "../../src/musicQuality/musicSourceRuntime";
import {
  getQualityOption,
  isQualitySource,
  getDefaultQualityKey,
} from "../../src/musicQuality/musicQualityPolicy";

export type MusicQualityChoice =
  | { kind: "kg"; quality: string }
  | { kind: "kg-lite"; quality: string }
  | { kind: "wy-br"; br: number }
  | { kind: "wy-level"; level: string }
  | { kind: "kw"; quality: string }
  | { kind: "ms"; quality: string }
  | { kind: "cloud" };

export function parseQualityKey(
  key?: string | null,
  bootstrap?: BootstrapConfigLike | null,
): MusicQualityChoice | null {
  const option = getQualityOption(key, bootstrap);
  if (!option) return null;
  switch (option.kind) {
    case "kg":
      return option.quality ? { kind: "kg", quality: option.quality } : null;
    case "kg-lite":
      return option.quality ? { kind: "kg-lite", quality: option.quality } : null;
    case "kw":
      return option.quality ? { kind: "kw", quality: option.quality } : null;
    case "wy-br":
      return typeof option.br === "number" ? { kind: "wy-br", br: option.br } : null;
    case "wy-level":
      return option.level ? { kind: "wy-level", level: option.level } : null;
    case "ms":
      return option.quality ? { kind: "ms", quality: option.quality } : null;
    case "cloud":
      return { kind: "cloud" };
    default:
      return null;
  }
}

export function qualityKeyMatchesSource(
  key: string | undefined,
  source: MusicSource,
  bootstrap?: BootstrapConfigLike | null,
) {
  if (!key || !isQualitySource(source)) return false;
  const option = getQualityOption(key, bootstrap);
  return Boolean(option && option.source === source);
}

export function toSourceQualityParams(input: {
  source: MusicSource;
  qualityKey?: string;
  quality?: string;
  br?: number;
  level?: string;
}, bootstrap?: BootstrapConfigLike | null) {
  const parsed = qualityKeyMatchesSource(input.qualityKey, input.source, bootstrap)
    ? parseQualityKey(input.qualityKey, bootstrap)
    : null;

  switch (input.source) {
    case "cloud":
      return { quality: undefined };
    case "kg":
      return { quality: parsed?.kind === "kg" ? parsed.quality : input.quality };
    case "kg-lite":
      return { quality: parsed?.kind === "kg-lite" ? parsed.quality : input.quality };
    case "kw":
      return { quality: parsed?.kind === "kw" ? parsed.quality : input.quality };
    case "wy":
      if (parsed?.kind === "wy-level") return { level: parsed.level };
      if (parsed?.kind === "wy-br") return { br: parsed.br };
      return { level: input.level, br: input.br };
    default:
      return { quality: parsed?.kind === "ms" ? parsed.quality : input.quality };
  }
}

export function defaultQualityKeyForSource(
  source: MusicSource,
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
) {
  if (isQualitySource(source)) {
    return getDefaultQualityKey(source, "vip", bootstrap, forDownload);
  }
  return "kg:128";
}
