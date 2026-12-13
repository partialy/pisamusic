import type { AccountSessionLike } from "../types/account";
import { isSystemVipActive } from "../types/account";
import {
  isTrialMusicSource,
  type BootstrapConfigLike,
  type OnlineMusicSource,
  type TrialMusicSource,
} from "./musicSourceRuntime";

export type QualitySource = OnlineMusicSource;
export type QualityAccessLevel = "guest" | "account" | "vip";

export type MusicQualityOption = {
  key: string;
  source: QualitySource;
  label: string;
  shortLabel: string;
  kind: "kg" | "kg-lite" | "wy-br" | "wy-level" | "kw" | "cloud" | "ms";
  quality?: string;
  br?: number;
  level?: string;
  rank?: number;
  downloadable?: boolean;
};

export type QualityAccessOption = MusicQualityOption & {
  enabled: boolean;
  loginRequired: boolean;
  unlockRequired: boolean;
  badge?: "需登录" | "解锁" | "仅下载" | "需授权" | "无此音质" | "状态未知";
  kgLiteState?: import("../types/kgLite").KgLiteQualityState;
};

export type PlaybackQualityPreference = Partial<Record<QualitySource, string>>;

export const PLAYBACK_QUALITY_SETTING_KEY = "playback-quality-preference";

const QUALITY_VALUE_PATTERN = /^[a-z0-9_]{1,32}$/;

export const KG_VIP_CATALOG: MusicQualityOption[] = [
  { key: "kg:128", source: "kg", label: "128 kbps MP3", shortLabel: "128", kind: "kg", quality: "128", rank: 0, downloadable: true },
  { key: "kg:320", source: "kg", label: "320 kbps MP3", shortLabel: "320", kind: "kg", quality: "320", rank: 1, downloadable: true },
  { key: "kg:flac", source: "kg", label: "FLAC", shortLabel: "FLAC", kind: "kg", quality: "flac", rank: 2, downloadable: true },
  { key: "kg:high", source: "kg", label: "无损 (high)", shortLabel: "HQ", kind: "kg", quality: "high", rank: 3, downloadable: true },
  { key: "kg:viper_atmos", source: "kg", label: "蝰蛇全景声", shortLabel: "VIPER", kind: "kg", quality: "viper_atmos", rank: 4, downloadable: true },
  { key: "kg:viper_clear", source: "kg", label: "蝰蛇超清音质", shortLabel: "CLEAR", kind: "kg", quality: "viper_clear", rank: 5, downloadable: true },
  { key: "kg:viper_tape", source: "kg", label: "蝰蛇母带", shortLabel: "TAPE", kind: "kg", quality: "viper_tape", rank: 6, downloadable: true },
  { key: "kg:viper_hifi", source: "kg", label: "蝰蛇 HiFi", shortLabel: "HIFI", kind: "kg", quality: "viper_hifi", rank: 7, downloadable: true },
  { key: "kg:dolby", source: "kg", label: "杜比全景声", shortLabel: "DOLBY", kind: "kg", quality: "dolby", rank: 8, downloadable: true },
  { key: "kg:multichannel", source: "kg", label: "多声道", shortLabel: "MULTI", kind: "kg", quality: "multichannel", rank: 9, downloadable: true },
  { key: "kg:acappella", source: "kg", label: "纯人声", shortLabel: "VOCAL", kind: "kg", quality: "acappella", rank: 10, downloadable: true },
  { key: "kg:super", source: "kg", label: "至臻音质", shortLabel: "SUPER", kind: "kg", quality: "super", rank: 11, downloadable: true },
];

export const KG_LITE_CATALOG: MusicQualityOption[] = [
  { key: "kg-lite:128", source: "kg-lite", label: "128 kbps MP3", shortLabel: "128", kind: "kg-lite", quality: "128", rank: 0, downloadable: true },
  { key: "kg-lite:320", source: "kg-lite", label: "320 kbps MP3", shortLabel: "320", kind: "kg-lite", quality: "320", rank: 1, downloadable: true },
  { key: "kg-lite:flac", source: "kg-lite", label: "FLAC", shortLabel: "FLAC", kind: "kg-lite", quality: "flac", rank: 2, downloadable: true },
  { key: "kg-lite:high", source: "kg-lite", label: "无损 (high)", shortLabel: "HQ", kind: "kg-lite", quality: "high", rank: 3, downloadable: true },
  { key: "kg-lite:viper_atmos", source: "kg-lite", label: "蝰蛇全景声", shortLabel: "VIPER", kind: "kg-lite", quality: "viper_atmos", rank: 4, downloadable: true },
  { key: "kg-lite:viper_clear", source: "kg-lite", label: "蝰蛇超清音质", shortLabel: "CLEAR", kind: "kg-lite", quality: "viper_clear", rank: 5, downloadable: true },
  { key: "kg-lite:viper_tape", source: "kg-lite", label: "蝰蛇母带", shortLabel: "TAPE", kind: "kg-lite", quality: "viper_tape", rank: 6, downloadable: true },
  { key: "kg-lite:viper_hifi", source: "kg-lite", label: "蝰蛇 HiFi", shortLabel: "HIFI", kind: "kg-lite", quality: "viper_hifi", rank: 7, downloadable: true },
  { key: "kg-lite:dolby", source: "kg-lite", label: "杜比全景声", shortLabel: "DOLBY", kind: "kg-lite", quality: "dolby", rank: 8, downloadable: true },
  { key: "kg-lite:multichannel", source: "kg-lite", label: "多声道", shortLabel: "MULTI", kind: "kg-lite", quality: "multichannel", rank: 9, downloadable: true },
  { key: "kg-lite:acappella", source: "kg-lite", label: "纯人声", shortLabel: "VOCAL", kind: "kg-lite", quality: "acappella", rank: 10, downloadable: true },
  { key: "kg-lite:super", source: "kg-lite", label: "至臻音质", shortLabel: "SUPER", kind: "kg-lite", quality: "super", rank: 11, downloadable: true },
];

export const WY_VIP_CATALOG: MusicQualityOption[] = [
  { key: "wy-br:128000", source: "wy", label: "[码率] 128 kbps", shortLabel: "128", kind: "wy-br", br: 128000, rank: 0, downloadable: true },
  { key: "wy-br:320000", source: "wy", label: "[码率] 320 kbps", shortLabel: "320", kind: "wy-br", br: 320000, rank: 2, downloadable: true },
  { key: "wy-br:999000", source: "wy", label: "[码率] 999000（最大）", shortLabel: "SQ", kind: "wy-br", br: 999000, rank: 3, downloadable: true },
  { key: "wy-level:standard", source: "wy", label: "[音质等级] 标准 standard", shortLabel: "STD", kind: "wy-level", level: "standard", rank: 0, downloadable: true },
  { key: "wy-level:higher", source: "wy", label: "[音质等级] 较高 higher", shortLabel: "HQ", kind: "wy-level", level: "higher", rank: 1, downloadable: true },
  { key: "wy-level:exhigh", source: "wy", label: "[音质等级] 极高 exhigh", shortLabel: "SQ", kind: "wy-level", level: "exhigh", rank: 2, downloadable: true },
  { key: "wy-level:lossless", source: "wy", label: "[音质等级] 无损 lossless", shortLabel: "FLAC", kind: "wy-level", level: "lossless", rank: 3, downloadable: true },
  { key: "wy-level:hires", source: "wy", label: "[音质等级] Hi-Res", shortLabel: "RES", kind: "wy-level", level: "hires", rank: 4, downloadable: true },
  { key: "wy-level:jyeffect", source: "wy", label: "[音质等级] 高清环绕声", shortLabel: "HQ", kind: "wy-level", level: "jyeffect", rank: 5, downloadable: true },
  { key: "wy-level:sky", source: "wy", label: "[音质等级] 沉浸环绕声", shortLabel: "SKY", kind: "wy-level", level: "sky", rank: 6, downloadable: true },
  { key: "wy-level:dolby", source: "wy", label: "[音质等级] 杜比全景声", shortLabel: "DOLBY", kind: "wy-level", level: "dolby", rank: 7, downloadable: true },
  { key: "wy-level:jymaster", source: "wy", label: "[音质等级] 超清母带", shortLabel: "CLEAR", kind: "wy-level", level: "jymaster", rank: 8, downloadable: true },
  { key: "wy-level:vivid", source: "wy", label: "[音质等级] 臻音全景声", shortLabel: "VIVID", kind: "wy-level", level: "vivid", rank: 9, downloadable: true },
];

export const KW_CATALOG: MusicQualityOption[] = [
  { key: "kw:standard", source: "kw", label: "标准 standard", shortLabel: "STD", kind: "kw", quality: "standard", rank: 0, downloadable: true },
  { key: "kw:exhigh", source: "kw", label: "极高 exhigh", shortLabel: "SQ", kind: "kw", quality: "exhigh", rank: 1, downloadable: true },
  { key: "kw:lossless", source: "kw", label: "无损 lossless", shortLabel: "FLAC", kind: "kw", quality: "lossless", rank: 2, downloadable: true },
];

export const CLOUD_CATALOG: MusicQualityOption[] = [
  { key: "cloud:default", source: "cloud", label: "默认", shortLabel: "默认", kind: "cloud", rank: 0, downloadable: true },
];

const MS_VALUE_META: Record<string, { label: string; shortLabel: string }> = {
  master: { label: "32 bit 母带", shortLabel: "MASTER" },
  dts_x: { label: "DTS:X", shortLabel: "DTS:X" },
  atmos: { label: "臻品音质 2.0", shortLabel: "2.0" },
  atmos_51: { label: "臻品全景声 5.1", shortLabel: "5.1" },
  atmos_71: { label: "臻品全景声 7.1", shortLabel: "7.1" },
  dolby: { label: "杜比全景声", shortLabel: "DOLBY" },
  nac: { label: "AI Codec", shortLabel: "NAC" },
  ultra: { label: "OGG 640K", shortLabel: "640K" },
  ogg_320: { label: "OGG 320K", shortLabel: "320K" },
  ogg_192: { label: "OGG 192K", shortLabel: "192K" },
  ogg_96: { label: "OGG 96K", shortLabel: "96K" },
  aac_192: { label: "AAC 192K", shortLabel: "192K" },
  aac_96: { label: "AAC 96K", shortLabel: "96K" },
  aac_48: { label: "AAC 48K", shortLabel: "48K" },
  spatial: { label: "空间音频", shortLabel: "SPATIAL" },
  hires: { label: "Hi-Res 无损", shortLabel: "RES" },
  lossless: { label: "无损音质", shortLabel: "FLAC" },
  high: { label: "高品质", shortLabel: "HQ" },
  higher: { label: "较高品质", shortLabel: "HIGH" },
  standard: { label: "标准音质", shortLabel: "STD" },
  low: { label: "低品质", shortLabel: "LOW" },
  preview: { label: "试听片段", shortLabel: "试听" },
};

const MS_DEFAULT_TIERS: Record<TrialMusicSource, readonly string[]> = {
  qq: ["standard"],
  soda: ["standard", "higher", "high", "spatial", "lossless", "hires", "preview"],
  migu: ["low", "standard", "high", "lossless", "hires", "spatial", "master"],
  qianqian: ["low", "standard", "high", "lossless"],
  fivesing: ["standard", "higher", "high"],
  bilibili: ["low", "standard", "high"],
  apple: ["preview"],
  jamendo: ["standard"],
  joox: ["standard"],
};

function buildTrialCatalog(source: TrialMusicSource): MusicQualityOption[] {
  const tiers = MS_DEFAULT_TIERS[source];
  return tiers.map((value, idx) => {
    const meta = MS_VALUE_META[value] ?? { label: value, shortLabel: value.toUpperCase() };
    return {
      key: `${source}:${value}`,
      source,
      label: meta.label,
      shortLabel: meta.shortLabel,
      kind: "ms",
      quality: value,
      // SODA 的试听放在展示末尾，但语义等级仍为 0。
      rank: source === "soda" ? (value === "preview" ? 0 : idx + 1) : idx,
      downloadable: source !== "apple" && value !== "preview",
    };
  });
}

const MS_CATALOGS: Record<TrialMusicSource, MusicQualityOption[]> = {
  qq: buildTrialCatalog("qq"),
  soda: buildTrialCatalog("soda"),
  migu: buildTrialCatalog("migu"),
  qianqian: buildTrialCatalog("qianqian"),
  fivesing: buildTrialCatalog("fivesing"),
  bilibili: buildTrialCatalog("bilibili"),
  apple: buildTrialCatalog("apple"),
  jamendo: buildTrialCatalog("jamendo"),
  joox: buildTrialCatalog("joox"),
};

const ALL_CATALOG_OPTIONS: MusicQualityOption[] = [
  ...KG_VIP_CATALOG,
  ...KG_LITE_CATALOG,
  ...WY_VIP_CATALOG,
  ...KW_CATALOG,
  ...CLOUD_CATALOG,
  ...Object.values(MS_CATALOGS).flat(),
];

const CATALOG_OPTION_MAP = new Map<string, MusicQualityOption>(
  ALL_CATALOG_OPTIONS.map((opt) => [opt.key, opt]),
);

export function isQualitySource(source: string | null | undefined): source is QualitySource {
  return source === "kg"
    || source === "kg-lite"
    || source === "wy"
    || source === "kw"
    || source === "cloud"
    || isTrialMusicSource(source);
}

export function getQualityAccessLevel(
  session: AccountSessionLike | null | undefined,
  now = Date.now(),
): QualityAccessLevel {
  if (!session) return "guest";
  const loggedIn = "loggedIn" in session ? session.loggedIn : session.isLogin;
  if (!loggedIn) return "guest";
  if (isSystemVipActive(session, now)) return "vip";
  return "account";
}

export function parseDynamicQualityOption(
  key: string | null | undefined,
  override?: { label?: string; value?: string; rank?: number; downloadable?: boolean },
): MusicQualityOption | null {
  if (!key || typeof key !== "string") return null;
  const separator = key.indexOf(":");
  if (separator <= 0 || separator === key.length - 1) return null;
  const prefix = key.slice(0, separator);
  const rawValue = key.slice(separator + 1);
  if (!QUALITY_VALUE_PATTERN.test(rawValue)) return null;
  if (override?.value && override.value !== rawValue) return null;

  const existing = CATALOG_OPTION_MAP.get(key);
  const label = override?.label?.trim() || existing?.label || rawValue;
  const shortLabel = existing?.shortLabel || (prefix === "qq" ? MS_VALUE_META[rawValue]?.shortLabel : undefined) || rawValue.toUpperCase().slice(0, 6);
  const rank = typeof override?.rank === "number" ? override.rank : existing?.rank ?? -1;

  if (prefix === "kg") {
    return { key, source: "kg", label, shortLabel, kind: "kg", quality: rawValue, rank, downloadable: override?.downloadable ?? true };
  }
  if (prefix === "kg-lite") {
    if (existing?.source !== "kg-lite") return null;
    return { ...existing, label, shortLabel, rank, downloadable: override?.downloadable ?? existing.downloadable };
  }
  if (prefix === "kw") {
    return { key, source: "kw", label, shortLabel, kind: "kw", quality: rawValue, rank, downloadable: override?.downloadable ?? true };
  }
  if (prefix === "wy-br") {
    const br = Number(rawValue);
    if (!Number.isFinite(br) || br <= 0) return null;
    return { key, source: "wy", label, shortLabel, kind: "wy-br", br, rank, downloadable: override?.downloadable ?? true };
  }
  if (prefix === "wy-level") {
    return { key, source: "wy", label, shortLabel, kind: "wy-level", level: rawValue, rank, downloadable: override?.downloadable ?? true };
  }
  if (prefix === "cloud" && rawValue === "default") {
    return { key, source: "cloud", label, shortLabel, kind: "cloud", rank, downloadable: override?.downloadable ?? true };
  }
  if (isTrialMusicSource(prefix)) {
    if (rawValue === "preview" && prefix !== "soda" && prefix !== "apple") return null;
    const downloadable = (override?.downloadable ?? (prefix !== "apple" && rawValue !== "preview"))
      && prefix !== "apple"
      && rawValue !== "preview";
    return { key, source: prefix, label, shortLabel, kind: "ms", quality: rawValue, rank, downloadable };
  }
  return null;
}

export function canQualityOptionDownload(source: QualitySource, option: MusicQualityOption): boolean {
  if (option.source !== source) return false;
  if (source === "apple") return false;
  if (option.kind === "ms" && option.quality === "preview") return false;
  return option.downloadable !== false;
}

function resolveCatalogForSource(
  source: QualitySource,
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
): MusicQualityOption[] {
  const configured = bootstrap?.musicSources?.qualities?.[source];
  if (Array.isArray(configured)) {
    const seen = new Set<string>();
    const options: MusicQualityOption[] = [];
    for (const tier of configured) {
      if (!tier?.key || !tier?.label?.trim()) continue;
      const option = parseDynamicQualityOption(tier.key, {
        label: tier.label,
        value: tier.value,
        rank: tier.rank,
        downloadable: tier.downloadable,
      });
      if (!option || option.source !== source || seen.has(option.key)) continue;
      if (forDownload && !canQualityOptionDownload(source, option)) continue;
      seen.add(option.key);
      options.push(option);
    }
    return options;
  }

  const legacy =
    source === "kw"
      ? KW_CATALOG
      : source === "cloud"
        ? CLOUD_CATALOG
        : source === "kg"
          ? KG_VIP_CATALOG
          : source === "kg-lite"
            ? KG_LITE_CATALOG
            : source === "wy"
              ? WY_VIP_CATALOG
              : MS_CATALOGS[source];
  return forDownload ? legacy.filter((opt) => canQualityOptionDownload(source, opt)) : legacy;
}

export function isPlaybackLowestRouteEnabled(bootstrap?: BootstrapConfigLike | null): boolean {
  return bootstrap?.playbackQuality?.lowestQualityRouteEnabled === true;
}

export function isPlaybackQualityUnlocked(
  _access: QualityAccessLevel,
  _bootstrap?: BootstrapConfigLike | null,
): boolean {
  return true;
}

export function getLowestPlaybackOption(
  source: QualitySource,
  bootstrap?: BootstrapConfigLike | null,
): MusicQualityOption | null {
  const catalog = resolveCatalogForSource(source, bootstrap);
  if (source === "cloud") return catalog[0] ?? null;
  return catalog.find(opt => (source !== "wy" || opt.kind === "wy-level") && !(source === "soda" && opt.quality === "preview")) ?? null;
}

export function getAllowedPlaybackOptions(source: QualitySource, access: QualityAccessLevel, bootstrap?: BootstrapConfigLike | null): MusicQualityOption[] {
  const catalog = resolveCatalogForSource(source, bootstrap);
  if (access === "vip" || source === "cloud") return catalog;
  if (isPlaybackLowestRouteEnabled(bootstrap)) {
    const lowest = getLowestPlaybackOption(source, bootstrap);
    return lowest ? [lowest] : [];
  }
  return catalog.filter(opt => !(source === "soda" && opt.quality === "preview"));
}

export function getVisibleQualityOptions(
  source: QualitySource,
  access: QualityAccessLevel,
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
): QualityAccessOption[] {
  const unlocked = forDownload || source === "cloud" || isPlaybackQualityUnlocked(access, bootstrap);
  const allowed = unlocked ? null : new Set(getAllowedPlaybackOptions(source, access, bootstrap).map(opt => opt.key));
  return resolveCatalogForSource(source, bootstrap, forDownload)
    .filter(opt => forDownload || access === "vip" || source !== "soda" || opt.quality !== "preview")
    .map(opt => {
      const enabled = unlocked || allowed!.has(opt.key);
      return { ...opt, enabled, loginRequired: false, unlockRequired: false, ...(!enabled ? { badge: "仅下载" as const } : {}) };
    });
}

export function isSelectablePlaybackQualityKey(
  source: QualitySource,
  qualityKey: string | null | undefined,
  access: QualityAccessLevel,
  bootstrap?: BootstrapConfigLike | null,
): boolean {
  if (!qualityKey) return false;
  if (source === "cloud" || isPlaybackQualityUnlocked(access, bootstrap)) {
    return getVisibleQualityOptions(source, access, bootstrap, false).some(opt => opt.key === qualityKey);
  }
  return getAllowedPlaybackOptions(source, access, bootstrap).some(opt => opt.key === qualityKey);
}

export function isKnownQualityKey(
  source: QualitySource,
  qualityKey: string | null | undefined,
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
): boolean {
  if (!qualityKey) return false;
  if (forDownload && (source === "kg" || source === "kg-lite" || source === "wy" || source === "qq")) {
    const option = parseDynamicQualityOption(qualityKey);
    return Boolean(option && option.source === source && canQualityOptionDownload(source, option));
  }
  const configured = bootstrap?.musicSources?.qualities?.[source];
  if (Array.isArray(configured)) {
    return resolveCatalogForSource(source, bootstrap, forDownload).some((opt) => opt.key === qualityKey);
  }
  const option = parseDynamicQualityOption(qualityKey);
  if (!option || option.source !== source) return false;
  return !forDownload || canQualityOptionDownload(source, option);
}

export function isQualityKeyAllowed(
  source: QualitySource,
  qualityKey: string | null | undefined,
  access: QualityAccessLevel,
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
): boolean {
  if (forDownload || access === "vip" || source === "cloud") return isKnownQualityKey(source, qualityKey, bootstrap, forDownload);
  return getAllowedPlaybackOptions(source, access, bootstrap).some(opt => opt.key === qualityKey);
}

export function getDefaultQualityKey(
  source: QualitySource,
  access: QualityAccessLevel = "vip",
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
): string {
  if (!forDownload && access !== "vip" && source !== "cloud") return getAllowedPlaybackOptions(source, access, bootstrap)[0]?.key ?? "";
  const options = resolveCatalogForSource(source, bootstrap, forDownload);
  switch (source) {
    case "cloud":
      return "cloud:default";
    case "kg":
      return options.find((opt) => opt.key === "kg:128")?.key ?? options[0]?.key ?? "kg:128";
    case "kg-lite":
      return options.find((opt) => opt.key === "kg-lite:128")?.key ?? options[0]?.key ?? "kg-lite:128";
    case "wy":
      return options.find((opt) => opt.key === "wy-br:128000")?.key
        ?? options.find((opt) => opt.key === "wy-level:standard")?.key
        ?? options[0]?.key
        ?? "wy-br:128000";
    case "kw":
      return options.find((opt) => opt.key === "kw:standard")?.key ?? options[0]?.key ?? "kw:standard";
    case "qq":
      return options[0]?.key ?? "qq:standard";
    default:
      return options.find((opt) => opt.quality === "standard")?.key ?? options[0]?.key ?? "";
  }
}

export function normalizeQualityKeyForAccess(
  source: QualitySource,
  requestedKey: string | null | undefined,
  access: QualityAccessLevel,
  bootstrap?: BootstrapConfigLike | null,
  forDownload = false,
): string {
  if (!forDownload && access !== "vip" && source !== "cloud") {
    if (isPlaybackLowestRouteEnabled(bootstrap)) {
      return getLowestPlaybackOption(source, bootstrap)?.key ?? "";
    }

  }
  if (requestedKey && isQualityKeyAllowed(source, requestedKey, access, bootstrap, forDownload)) {
    return requestedKey;
  }
  return getDefaultQualityKey(source, access, bootstrap, forDownload);
}

export function getQualityOption(
  key?: string | null,
  bootstrap?: BootstrapConfigLike | null,
): MusicQualityOption | null {
  if (!key) return null;
  if (bootstrap?.musicSources?.qualities) {
    for (const tiers of Object.values(bootstrap.musicSources.qualities)) {
      const matched = tiers?.find((tier) => tier?.key === key);
      if (matched) {
        const dynamic = parseDynamicQualityOption(key, {
          label: matched.label,
          value: matched.value,
          rank: matched.rank,
          downloadable: matched.downloadable,
        });
        if (dynamic) return dynamic;
      }
    }
  }
  return CATALOG_OPTION_MAP.get(key) ?? parseDynamicQualityOption(key);
}

export function getDownloadQualityRank(
  key: string,
  bootstrap?: BootstrapConfigLike | null,
): number {
  const option = getQualityOption(key, bootstrap);
  if (!option) return -1;
  return typeof option.rank === "number" ? option.rank : -1;
}

export function getDownloadQualityCandidates(
  source: QualitySource,
  requestedKey: string,
  bootstrap?: BootstrapConfigLike | null,
): string[] {
  const rank = getDownloadQualityRank(requestedKey, bootstrap);
  if (rank < 0) return [requestedKey];
  const fallback = resolveCatalogForSource(source, bootstrap, true)
    .filter((opt) => typeof opt.rank === "number" && opt.rank >= 0 && opt.rank <= rank)
    .sort((a, b) => (b.rank ?? 0) - (a.rank ?? 0))
    .map((opt) => opt.key);
  return [...new Set([requestedKey, ...fallback])];
}
