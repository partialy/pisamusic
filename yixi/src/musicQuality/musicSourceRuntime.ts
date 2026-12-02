export type AllSongSource =
  | "kg"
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

export type BootstrapUserPermissions = {
  downloadEnabled: boolean;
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

export type BootstrapConfigLike = {
  playbackQuality?: {
    nonVipQualityCount?: number;
    lowestQualityRouteEnabled?: boolean;
    wyRealIp?: string;
  };
  endpoints?: Record<string, string>;
  musicService?: BootstrapMusicService;
  musicSources?: BootstrapMusicSources;
  userPermissions?: BootstrapUserPermissions;
};

export const ALL_SONG_SOURCES: readonly AllSongSource[] = [
  "kg",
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
  kg: { shortLabel: "K", label: "酷狗", color: "var(--color-primary)" },
  wy: { shortLabel: "Y", label: "网易云", color: "#F56C6C" },
  kw: { shortLabel: "W", label: "酷我", color: "#E6A23C" },
  cloud: { shortLabel: "C", label: "云盘", color: "var(--color-source-cloud)" },
  local: { shortLabel: "LOCAL", label: "本地", color: "#67C23A" },
  qq: { shortLabel: "Q", label: "QQ音乐", color: "#2E713C" },
  soda: { shortLabel: "S", label: "汽水音乐", color: "#23714B" },
  migu: { shortLabel: "M", label: "咪咕音乐", color: "#DA868C" },
  qianqian: { shortLabel: "千", label: "千千音乐", color: "#749CCE" },
  fivesing: { shortLabel: "5", label: "5sing", color: "#AC92CB" },
  bilibili: { shortLabel: "B", label: "哔哩哔哩", color: "#DD85AE" },
  apple: { shortLabel: "A", label: "Apple Music", color: "#DE717A" },
  jamendo: { shortLabel: "JM", label: "Jamendo", color: "#7C6AC8" },
  joox: { shortLabel: "JX", label: "JOOX", color: "#159B72" },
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

export function getSourceTagLabel(
  source: string | null | undefined,
  showKuwoMusicServiceLabel = false,
): string {
  if (!source) return "";
  if (source === "kw" && showKuwoMusicServiceLabel) return "WN";
  if (isAllSongSource(source)) return MUSIC_SOURCE_TAG_META[source].shortLabel;
  return source.toUpperCase();
}

export function getSourceTagColor(source: string | null | undefined): string {
  if (isAllSongSource(source)) return MUSIC_SOURCE_TAG_META[source].color;
  return "gray";
}

export function getSourceDisplayName(
  source: string | null | undefined,
  showKuwoMusicServiceLabel = false,
): string {
  return getSourceTagLabel(source, showKuwoMusicServiceLabel) || "未知";
}

export function canMusicSource(
  source: string | null | undefined,
  capability: MusicCapability,
  bootstrap?: BootstrapConfigLike | null,
  localMode = false,
): boolean {
  if (!source) return false;
  if (capability === "accountLogin") {
    const cfg = bootstrap?.musicSources?.sources?.[source];
    return source === "qq" && !localMode && cfg?.enabled === true && cfg.capabilities?.includes(capability) === true;
  }
  if (capability.startsWith("playlist") && capability !== "playlist") {
    const cfg = bootstrap?.musicSources?.sources?.[source];
    if (capability === "playlistCategories" || capability === "playlistCategory") {
      if (!["kg", "wy", "qq"].includes(source) || localMode) return false;
      if ((source === "kg" || source === "wy") && !bootstrap?.musicSources) return true;
      return cfg?.enabled === true && Array.isArray(cfg.capabilities) && cfg.capabilities.includes(capability);
    }
    return !localMode && isMusicServiceSource(source) && cfg?.enabled === true &&
      Array.isArray(cfg.capabilities) && cfg.capabilities.includes(capability);
  }
  if (source === "local") {
    return capability === "play" || capability === "favorite" || capability === "playlist";
  }
  if (capability === "download" && bootstrap?.userPermissions?.downloadEnabled === false) {
    return false;
  }
  if (source === "cloud") {
    if (capability !== "play" && capability !== "download") return true;
    const cfg = bootstrap?.musicSources?.sources?.cloud;
    return !cfg || (Array.isArray(cfg.capabilities) && cfg.capabilities.includes(capability));
  }
  if (localMode && capability !== "favorite" && capability !== "playlist") {
    return false;
  }
  const matrix = bootstrap?.musicSources;
  if (source === "kw" && (capability === "play" || capability === "quality" || capability === "download") &&
    !getMusicServiceBaseUrl("kw", bootstrap)) {
    return false;
  }
  if (matrix) {
    const cfg = matrix.sources?.[source];
    if (!cfg) return false;
    return Boolean(cfg.enabled) && Array.isArray(cfg.capabilities) && cfg.capabilities.includes(capability);
  }
  const legacyEnabled = bootstrap?.musicService?.enabledSources ?? [];
  switch (source) {
    case "kw":
      return capability !== "lyrics";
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

/** The old share capability continues to govern existing playlist sharing only. */
export function canShareOnlineSong(
  source: string | null | undefined, id: string,
  bootstrap?: BootstrapConfigLike | null, localMode = false,
): boolean {
  if (!isAllSongSource(source) || source === "local" || !id.trim() || localMode) return false;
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

export function getMusicServiceBaseUrl(
  source: string,
  bootstrap?: BootstrapConfigLike | null,
): string | null {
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
  if (source !== "migu" || !extra || typeof extra !== "object" || Array.isArray(extra)) {
    return undefined;
  }
  const record = extra as Record<string, unknown>;
  const cleaned: Record<string, string> = {};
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
  if (source === "joox") {
    try { const host = new URL(url).hostname; if (host === "hk.stream.music.joox.com" || host === "ak-hk.stream.music.joox.com") return { Referer: "https://www.joox.com/" }; } catch {}
    return {};
  }
  if (source !== "bilibili" || !url) return {};
  try {
    const host = new URL(url).hostname.toLowerCase();
    if (
      host.endsWith(".bilivideo.com")
      || host.endsWith(".bilivideo.cn")
      || host.endsWith(".bilivideo.net")
    ) {
      return { Referer: "https://www.bilibili.com/" };
    }
  } catch {
    return {};
  }
  return {};
}
