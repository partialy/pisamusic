export type AllSongSource =
  | "kg"
  | "kg-lite"
  | "wy"
  | "kw"
  | "cloud"
  | "local"
  | "qq"
  | "soda"
  | "migu"
  | "qianqian"
  | "fivesing"
  | "bilibili"
  | "apple"
  | "jamendo"
  | "joox";

export type OnlineMusicSource = Exclude<AllSongSource, "local">;
export type TrialMusicSource =
  | "qq"
  | "soda"
  | "migu"
  | "qianqian"
  | "fivesing"
  | "bilibili"
  | "apple"
  | "jamendo"
  | "joox";
export type MusicServiceSource = "kw" | TrialMusicSource;
export type MusicCapability =
  | "search"
  | "play"
  | "quality"
  | "download"
  | "lyrics"
  | "favorite"
  | "playlist"
  | "share"
  | "playlistSearch"
  | "playlistTracks"
  | "playlistParse"
  | "playlistRecommended"
  | "playlistCategories"
  | "playlistCategory"
  | "accountLogin";

export type PermissionModuleKey =
  | "cloud_music"
  | "song_recognition"
  | "firefly"
  | "kl_auto"
  | "contact_author"
  | "custom_source"
  | "listen_together"
  | "checkin"
  | "redemption"
  | "feedback"
  | "qa_interaction"
  | "music_share"
  | "cloud_sync";

export const PERMISSION_DENIED_MESSAGE = "该功能暂未开放";

export type BootstrapVipPrivileges = {
  unrestrictedPlaybackQuality?: boolean;
  bypassPlaybackFallback?: boolean;
  bypassDownloadFallback?: boolean;
  bypassDailyHardLimit?: boolean;
  bypassDeviceQuota?: boolean;
};

export type BootstrapUserPermissions = {
  policyRevision?: number;
  playEnabled?: boolean;
  downloadEnabled: boolean;
  modules?: Partial<Record<PermissionModuleKey, boolean>>;
  vipPrivileges?: BootstrapVipPrivileges;
};

export type BootstrapMusicQuality = {
  key: string;
  value: string;
  label: string;
  rank: number;
  downloadable: boolean;
};

export type BootstrapMusicSource = {
  enabled: boolean;
  trial: boolean;
  capabilities?: string[];
  serviceBaseUrl?: string | null;
  endpointConfigured?: boolean;
  trialLabel?: string | null;
};

export type BootstrapKuwoRoutes = {
  legacySearch: boolean;
  musicServiceSearch: boolean;
  playbackRoute?: string | null;
};

export type BootstrapMusicSources = {
  sources?: Record<string, BootstrapMusicSource>;
  kuwo?: BootstrapKuwoRoutes | null;
  qualities?: Record<string, BootstrapMusicQuality[]>;
};

export type BootstrapMusicService = {
  enabledSources?: string[];
};

export type BootstrapPlaybackSourceFallbackRuleLike = {
  enabled?: boolean;
  mode?: string;
  sources?: string[];
  sourcesWithKgLite?: string[];
  minMatchScore?: number;
  maxDurationDiffSec?: number;
  searchLimit?: number;
  matchCacheTtlSec?: number;
  negativeCacheTtlSec?: number;
};

export type BootstrapPlaybackSourceFallbackLike = {
  schemaVersion?: number;
  revision?: number;
  rules?: Record<string, BootstrapPlaybackSourceFallbackRuleLike>;
};

export type BootstrapConfigLike = {
  playbackQuality?: {
    nonVipQualityCount?: number;
    lowestQualityRouteEnabled?: boolean;
    wyRealIp?: string;
  };
  playbackSourceFallback?: BootstrapPlaybackSourceFallbackLike | null;
  endpoints?: Record<string, string>;
  musicService?: BootstrapMusicService;
  musicSources?: BootstrapMusicSources;
  userPermissions?: BootstrapUserPermissions;
};

export const ALL_SONG_SOURCES: readonly AllSongSource[] = [
  "kg",
  "kg-lite",
  "wy",
  "kw",
  "cloud",
  "local",
  "qq",
  "soda",
  "migu",
  "qianqian",
  "fivesing",
  "bilibili",
  "apple",
  "jamendo",
  "joox",
];

export const TRIAL_MUSIC_SOURCES: readonly TrialMusicSource[] = [
  "qq",
  "soda",
  "migu",
  "qianqian",
  "fivesing",
  "bilibili",
  "apple",
  "jamendo",
  "joox",
];

export const MUSIC_SERVICE_SOURCES: readonly MusicServiceSource[] = [
  "kw",
  ...TRIAL_MUSIC_SOURCES,
];

export const LISTEN_TOGETHER_ALLOWED_SOURCES: readonly OnlineMusicSource[] =
  ALL_SONG_SOURCES.filter((source): source is OnlineMusicSource => source !== "local");

export const KG_LITE_EXTRA_KEYS = [
  "album_id",
  "album_audio_id",
] as const;

const KG_LITE_EXTRA_VALUE_PATTERN = /^[a-zA-Z0-9_-]{1,64}$/;

export const MIGU_EXTRA_KEYS = [
  "content_id",
  "resource_type",
  "format_type",
  "copyright_id",
  "song_id",
  "album_id",
] as const;

const MIGU_EXTRA_VALUE_PATTERN = /^[a-zA-Z0-9_-]{1,191}$/;

export const MUSIC_SOURCE_TAG_META: Record<
  AllSongSource,
  { shortLabel: string; label: string; color: string }
> = {
  kg: { shortLabel: "K", label: "KG", color: "#2897ff" },
  "kg-lite": { shortLabel: "L", label: "KL", color: "var(--color-source-kg-lite)" },
  wy: { shortLabel: "Y", label: "WY", color: "#F56C6C" },
  kw: { shortLabel: "W", label: "KW", color: "#E6A23C" },
  cloud: { shortLabel: "C", label: "云盘", color: "var(--color-source-cloud)" },
  local: { shortLabel: "L", label: "本地", color: "#67C23A" },
  qq: { shortLabel: "Q", label: "QQ", color: "#2E713C" },
  soda: { shortLabel: "S", label: "SD", color: "#23714B" },
  migu: { shortLabel: "M", label: "MG", color: "#DA868C" },
  qianqian: { shortLabel: "QI", label: "QI", color: "#749CCE" },
  fivesing: { shortLabel: "5", label: "5S", color: "#AC92CB" },
  bilibili: { shortLabel: "B", label: "BL", color: "#DD85AE" },
  apple: { shortLabel: "A", label: "AP", color: "#DE717A" },
  jamendo: { shortLabel: "JM", label: "JM", color: "#7C6AC8" },
  joox: { shortLabel: "JX", label: "JX", color: "#159B72" },
};

export function isAllSongSource(source: string | null | undefined): source is AllSongSource {
  return typeof source === "string" && (ALL_SONG_SOURCES as readonly string[]).includes(source);
}

export function isTrialMusicSource(source: string | null | undefined): source is TrialMusicSource {
  return typeof source === "string" && (TRIAL_MUSIC_SOURCES as readonly string[]).includes(source);
}

export function isMusicServiceSource(source: string | null | undefined): source is MusicServiceSource {
  return typeof source === "string" && (MUSIC_SERVICE_SOURCES as readonly string[]).includes(source);
}

function getSourceLabelKey(source: string): string {
  switch (source.trim().toLowerCase()) {
    case "kugou": return "kg";
    case "netease": return "wy";
    case "kl":
    case "kgl": return "kg-lite";
    case "tx": return "qq";
    case "mg": return "migu";
    case "kw:ms": return "wn";
    default: return source.trim().toLowerCase();
  }
}

export function getSourceTagLabel(
  source: string | null | undefined,
  showKuwoMusicServiceLabel = false,
): string {
  if (!source) return "";
  const key = getSourceLabelKey(source);
  if (key === "wn" || (key === "kw" && showKuwoMusicServiceLabel)) return "WN";
  return isAllSongSource(key) ? MUSIC_SOURCE_TAG_META[key].shortLabel : source.toUpperCase();
}

export function getSourceTagColor(source: string | null | undefined): string {
  if (!source) return "gray";
  const key = getSourceLabelKey(source);
  if (key === "wn") return MUSIC_SOURCE_TAG_META.kw.color;
  return isAllSongSource(key) ? MUSIC_SOURCE_TAG_META[key].color : "gray";
}

export function getSourceDisplayName(
  source: string | null | undefined,
  showKuwoMusicServiceLabel = false,
): string {
  if (!source) return "未知";
  const key = getSourceLabelKey(source);
  if (key === "wn" || (key === "kw" && showKuwoMusicServiceLabel)) return "WN";
  return isAllSongSource(key) ? MUSIC_SOURCE_TAG_META[key].label : source.toUpperCase();
}

const CORE_SONG_CAPABILITIES: readonly MusicCapability[] = [
  "search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share",
];
const KG_WY_CAPABILITIES = new Set<MusicCapability>([...CORE_SONG_CAPABILITIES, "playlistCategories", "playlistCategory"]);
const KG_LITE_CAPABILITIES = new Set(CORE_SONG_CAPABILITIES);
const KW_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share",
  "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended",
]);
const QQ_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share",
  "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended",
  "playlistCategories", "playlistCategory", "accountLogin",
]);
const SODA_MIGU_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share",
  "playlistSearch", "playlistTracks", "playlistParse",
]);
const BILIBILI_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "favorite", "playlist", "share",
  "playlistSearch", "playlistTracks", "playlistParse",
]);
const QIANQIAN_JAMENDO_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "favorite", "playlist", "share",
  "playlistTracks", "playlistParse",
]);
const FIVESING_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "lyrics", "favorite", "playlist", "playlistParse",
]);
const APPLE_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "favorite", "playlist", "share",
  "playlistSearch", "playlistTracks", "playlistParse",
]);
const JOOX_CAPABILITIES = new Set<MusicCapability>([
  "search", "play", "quality", "download", "lyrics", "favorite", "playlist",
]);
const LOCAL_CAPABILITIES = new Set<MusicCapability>(["play", "favorite", "playlist"]);
const CLOUD_CAPABILITIES = new Set<MusicCapability>(["play", "download", "favorite", "playlist", "lyrics"]);

const BUILT_IN_SOURCE_CAPABILITIES: Record<AllSongSource, ReadonlySet<MusicCapability>> = {
  kg: KG_WY_CAPABILITIES,
  "kg-lite": KG_LITE_CAPABILITIES,
  wy: KG_WY_CAPABILITIES,
  kw: KW_CAPABILITIES,
  cloud: CLOUD_CAPABILITIES,
  local: LOCAL_CAPABILITIES,
  qq: QQ_CAPABILITIES,
  soda: SODA_MIGU_CAPABILITIES,
  migu: SODA_MIGU_CAPABILITIES,
  qianqian: QIANQIAN_JAMENDO_CAPABILITIES,
  fivesing: FIVESING_CAPABILITIES,
  bilibili: BILIBILI_CAPABILITIES,
  apple: APPLE_CAPABILITIES,
  jamendo: QIANQIAN_JAMENDO_CAPABILITIES,
  joox: JOOX_CAPABILITIES,
};

const KW_REQUIRES_SERVICE_BASE_URL = new Set<MusicCapability>([
  "play", "quality", "download", "lyrics",
  "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended",
]);

export function canMusicSource(
  source: string | null | undefined,
  capability: MusicCapability,
  bootstrap?: BootstrapConfigLike | null,
  localMode = false,
): boolean {
  if (!isAllSongSource(source)) return false;
  if (source === "local") {
    return LOCAL_CAPABILITIES.has(capability);
  }
  if (capability === "play" && bootstrap?.userPermissions?.playEnabled === false) {
    return false;
  }
  if (capability === "download" && bootstrap?.userPermissions?.downloadEnabled === false) {
    return false;
  }
  if (source === "cloud") {
    if (capability !== "download") return true;
    const cfg = bootstrap?.musicSources?.sources?.cloud;
    return !cfg || (Array.isArray(cfg.capabilities) && cfg.capabilities.includes("download"));
  }
  if (localMode && capability !== "favorite" && capability !== "playlist") {
    return false;
  }
  if (capability === "accountLogin" && (source === "migu" || source === "fivesing" || source === "qianqian")) {
    const cfg = bootstrap?.musicSources?.sources?.[source];
    return cfg?.enabled === true && Array.isArray(cfg.capabilities) && cfg.capabilities.includes("accountLogin");
  }
  if (!BUILT_IN_SOURCE_CAPABILITIES[source].has(capability)) {
    return false;
  }
  const matrix = bootstrap?.musicSources;
  if (source === "kg-lite") {
    const cfg = matrix?.sources?.["kg-lite"];
    if (!cfg?.enabled) return false;
    if (capability === "play" || capability === "download") {
      const hasEndpoint = typeof cfg.endpointConfigured === "boolean"
        ? cfg.endpointConfigured
        : Boolean(getKgLiteServiceBaseUrl(bootstrap));
      if (!hasEndpoint) return false;
    }
    return Array.isArray(cfg.capabilities) && cfg.capabilities.includes(capability);
  }
  if (source === "kw" && KW_REQUIRES_SERVICE_BASE_URL.has(capability) &&
    !getMusicServiceBaseUrl("kw", bootstrap)) {
    return false;
  }
  if (matrix) {
    const cfg = matrix.sources?.[source];
    if (!cfg?.enabled) return false;
    if (capability === "download") {
      return Array.isArray(cfg.capabilities) && cfg.capabilities.includes("download");
    }
    return true;
  }
  const legacyEnabled = bootstrap?.musicService?.enabledSources ?? [];
  switch (source) {
    case "kw":
      return capability !== "lyrics" && !(capability.startsWith("playlist") && capability !== "playlist");
    case "qianqian":
    case "fivesing":
    case "bilibili":
    case "apple":
    case "jamendo":
    case "joox":
      return false;
    case "qq":
    case "soda":
    case "migu":
      return legacyEnabled.includes(source) && (
        capability === "search"
        || capability === "play"
        || (capability === "quality" && source !== "qq")
      );
    case "kg":
    case "wy":
      return true;
    default:
      return false;
  }
}

/** 现有音源的歌曲分享沿用启用状态，酷狗概念版需明确下发分享能力。 */
export function canShareOnlineSong(
  source: string | null | undefined, id: string,
  bootstrap?: BootstrapConfigLike | null, localMode = false,
): boolean {
  if (!isAllSongSource(source) || source === "local" || !id.trim() || /^pc:(kg|wy):/.test(id) || localMode) return false;
  if (source === "kg-lite") return /^[a-f0-9]{32}$/i.test(id.trim()) && canMusicSource(source, "share", bootstrap, localMode);
  if (source === "cloud") return true;
  const matrix = bootstrap?.musicSources;
  if (matrix) return matrix.sources?.[source]?.enabled === true;
  return canMusicSource(source, "play", bootstrap, localMode);
}

export function getMusicSourceTrialLabel(
  source: string | null | undefined,
  bootstrap?: BootstrapConfigLike | null,
  defaultLabel = "试运行",
): string | null {
  if (!source) return null;
  const matrix = bootstrap?.musicSources;
  const cfg = matrix?.sources?.[source];
  const enabled = cfg?.trial ?? (isTrialMusicSource(source) && !matrix);
  if (!enabled) return null;
  const custom = cfg?.trialLabel?.trim();
  return custom || defaultLabel;
}

export function getKuwoRouteConfig(bootstrap?: BootstrapConfigLike | null): {
  legacySearch: boolean;
  musicServiceSearch: boolean;
} {
  const kuwo = bootstrap?.musicSources?.kuwo;
  const legacySearch = kuwo?.legacySearch !== false;
  return {
    legacySearch,
    musicServiceSearch: Boolean(getMusicServiceBaseUrl("kw", bootstrap)) &&
      (kuwo?.musicServiceSearch !== false || (kuwo?.playbackRoute === "legacy" && legacySearch)),
  };
}

export function normalizeMusicServiceBaseUrl(raw: string | null | undefined): string | null {
  const trimmed = typeof raw === "string" ? raw.trim() : "";
  if (!trimmed) return null;
  try {
    const parsed = new URL(trimmed);
    const isLocalhost = parsed.hostname === "localhost" || parsed.hostname === "127.0.0.1";
    if (parsed.protocol !== "https:" && !(parsed.protocol === "http:" && isLocalhost)) {
      return null;
    }
    if (parsed.username || parsed.password || parsed.search || parsed.hash) {
      return null;
    }
    if (parsed.hostname.endsWith(".invalid")) {
      return null;
    }
    parsed.pathname = parsed.pathname.replace(/\/+$/, "") + "/";
    return parsed.toString();
  } catch {
    return null;
  }
}

/** 仅读取 bootstrap.musicSources.sources["kg-lite"].serviceBaseUrl，严禁回退 msBaseUrl 或 kgBaseUrl。 */
export function getKgLiteServiceBaseUrl(
  bootstrap?: BootstrapConfigLike | null,
): string | null {
  const raw = bootstrap?.musicSources?.sources?.["kg-lite"]?.serviceBaseUrl;
  return normalizeMusicServiceBaseUrl(raw);
}

/** Renderer 只接收展示和能力判定所需的配置。 */
export function sanitizeBootstrapForRenderer<T extends BootstrapConfigLike & { gatewaySign?: unknown }>(
  bootstrap: T,
): Omit<T, "gatewaySign"> {
  const { gatewaySign: _gatewaySign, ...rendererBootstrap } = bootstrap;
  const kgLite = rendererBootstrap.musicSources?.sources?.["kg-lite"];
  if (!kgLite || !rendererBootstrap.musicSources?.sources) return rendererBootstrap;
  const validUrl = normalizeMusicServiceBaseUrl(kgLite.serviceBaseUrl);
  const endpointConfigured = typeof kgLite.endpointConfigured === "boolean"
    ? kgLite.endpointConfigured
    : Boolean(validUrl);
  const { serviceBaseUrl: _stripped, ...rest } = kgLite;
  return {
    ...rendererBootstrap,
    musicSources: {
      ...rendererBootstrap.musicSources,
      sources: {
        ...rendererBootstrap.musicSources.sources,
        "kg-lite": {
          ...rest,
          enabled: Boolean(kgLite.enabled),
          endpointConfigured,
        },
      },
    },
  };
}

export function getMusicServiceBaseUrl(
  source: string,
  bootstrap?: BootstrapConfigLike | null,
): string | null {
  if (source === "kg-lite") return getKgLiteServiceBaseUrl(bootstrap);
  const matrixUrl = bootstrap?.musicSources?.sources?.[source]?.serviceBaseUrl;
  const normalizedMatrix = normalizeMusicServiceBaseUrl(matrixUrl);
  if (normalizedMatrix) return normalizedMatrix;
  if (source === "kw") return normalizeMusicServiceBaseUrl(bootstrap?.endpoints?.msBaseUrl);
  if (!bootstrap?.musicSources) {
    const legacyEnabled = bootstrap?.musicService?.enabledSources ?? [];
    if (legacyEnabled.includes(source)) {
      return normalizeMusicServiceBaseUrl(bootstrap?.endpoints?.msBaseUrl);
    }
  }
  return null;
}

export function sanitizeMusicServiceExtra(
  source: string | null | undefined,
  extra: unknown,
): Record<string, string> | undefined {
  if (!extra || typeof extra !== "object" || Array.isArray(extra)) {
    return undefined;
  }
  const record = extra as Record<string, unknown>;
  const cleaned: Record<string, string> = {};
  if (source === "kg-lite") {
    for (const key of KG_LITE_EXTRA_KEYS) {
      const raw = record[key];
      const value = typeof raw === "string"
        ? raw.trim()
        : typeof raw === "number" && Number.isSafeInteger(raw)
          ? String(raw)
          : "";
      if (value && KG_LITE_EXTRA_VALUE_PATTERN.test(value)) {
        cleaned[key] = value;
      }
    }
    return Object.keys(cleaned).length > 0 ? cleaned : undefined;
  }
  if (source === "qq") {
    for (const key of ["songmid", "media_mid", "album_mid", "song_id", "song_type"]) {
      const raw = record[key];
      const value = typeof raw === "string" ? raw.trim() : typeof raw === "number" && Number.isSafeInteger(raw) ? String(raw) : "";
      if (key === "song_type") {
        if (/^\d{1,4}$/.test(value) && Number(value) <= 1000) cleaned[key] = String(Number(value));
      } else if (key === "song_id" ? /^\d{1,20}$/.test(value) : /^[A-Za-z0-9]{1,32}$/.test(value)) {
        cleaned[key] = value;
      }
    }
    return Object.keys(cleaned).length ? cleaned : undefined;
  }
  if (source !== "migu") return undefined;
  for (const key of MIGU_EXTRA_KEYS) {
    const raw = record[key];
    const value = typeof raw === "string"
      ? raw.trim()
      : typeof raw === "number" && Number.isFinite(raw)
        ? String(raw)
        : "";
    if (value && MIGU_EXTRA_VALUE_PATTERN.test(value)) {
      cleaned[key] = value;
    }
  }
  return Object.keys(cleaned).length > 0 ? cleaned : undefined;
}

export function musicServiceMediaHeaders(source: string | null | undefined, url: string): Record<string, string> {
  if (!url) return {};
  if (source === "joox") return { Referer: "https://www.joox.com/" };
  if (source === "bilibili") return { Referer: "https://www.bilibili.com/" };
  return {};
}
