import { QQ_QUALITY_PRESET_MAP } from "../services/musicLinks/qq";
import { isMusicServiceBaseUrl, MUSIC_SERVICE_SOURCES, type MusicServiceConfig } from "./musicServiceConfig";
import {
  effectiveMusicQualityCatalog, isMusicQualityValueEditable, KG_LITE_QUALITY_VALUE_SET, MUSIC_QUALITY_CATALOG, parseCustomMusicQualitySlot,
  type MusicQualityOverrides, type MusicQualityTier,
} from "./musicQualityCatalog";

const STANDALONE_SERVICE_SOURCES = ["kg-lite"] as const;
const MATRIX_ONLY_SOURCES = ["qianqian", "fivesing", "bilibili", "apple", "spotify", "jamendo", "joox"] as const;
const MANAGED_SERVICE_SOURCES = [...MUSIC_SERVICE_SOURCES, ...MATRIX_ONLY_SOURCES] as const;
export const MUSIC_SOURCE_IDS = ["kg", ...STANDALONE_SERVICE_SOURCES, "wy", ...MANAGED_SERVICE_SOURCES, "cloud"] as const;
export type MusicSourceId = typeof MUSIC_SOURCE_IDS[number];
export const MUSIC_CAPABILITIES = ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended", "playlistCategories", "playlistCategory", "accountLogin"] as const;
export type MusicCapability = typeof MUSIC_CAPABILITIES[number];

const stable = ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share"] as const;
export const MUSIC_SOURCE_CAPABILITIES: Record<MusicSourceId, readonly MusicCapability[]> = {
  kg: [...stable, "playlistCategories", "playlistCategory"],
  "kg-lite": ["search", "play", "quality", "download", "lyrics", "share"],
  wy: [...stable, "playlistCategories", "playlistCategory"],
  kw: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended"],
  qq: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended", "playlistCategories", "playlistCategory", "accountLogin"],
  soda: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse"],
  migu: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse"],
  qianqian: ["search", "play", "quality", "download", "favorite", "playlist", "share", "playlistTracks", "playlistParse"],
  fivesing: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "playlistParse"],
  bilibili: ["search", "play", "quality", "download", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse"],
  apple: ["search", "play", "quality", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse"],
  spotify: [],
  jamendo: ["search", "play", "quality", "download", "favorite", "playlist", "share", "playlistTracks", "playlistParse"],
  joox: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist"],
  cloud: ["play", "download"],
};

export const MUSIC_LEGACY_ENDPOINTS = [
  "kgBaseUrl", "wyBaseUrl", "kwBaseUrl", "proxyBaseUrl", "kgSongUrl", "wySongUrl", "wySongUrlV1",
  "kgProxyUrl", "wyProxyUrl", "kwProxyUrl",
] as const;
export const MUSIC_ENDPOINT_KEYS: ReadonlySet<string> = new Set([...MUSIC_LEGACY_ENDPOINTS, "msBaseUrl"]);
const defaultLegacyEndpoints: Record<string, string> = {
  kgBaseUrl: "https://gateway.partialy.cn/kg-service/",
  wyBaseUrl: "https://gateway.partialy.cn/wy-service/",
  proxyBaseUrl: "https://gateway.partialy.cn/proxy-service/",
  kwBaseUrl: "https://gateway.partialy.cn/proxy-service/proxy/kw/",
  kgSongUrl: "https://gateway.partialy.cn/proxy-service/proxy/kg/song/url",
  wySongUrl: "https://gateway.partialy.cn/proxy-service/proxy/wy/song/url",
  wySongUrlV1: "https://gateway.partialy.cn/proxy-service/proxy/wy/song/url/v1",
};

const KUWO_ROUTES = ["legacy", "prefer-music-service", "music-service"] as const;
type KuwoRoute = typeof KUWO_ROUTES[number];
export const MUSIC_TRIAL_LABEL_MAX_LENGTH = 16;
type SourceConfig = {
  enabled: boolean;
  trial: boolean;
  trialLabel?: string;
  disabledCapabilities: MusicCapability[];
  serviceBaseUrl?: string;
};
type KuwoConfig = { legacySearch: boolean; musicServiceSearch: boolean; playbackRoute: KuwoRoute };

export type MusicApiRouteMode = "direct" | "proxy";
export type MusicSourcesConfig = {
  apiRouteMode?: MusicApiRouteMode;
  apiRouteRevision?: number;
  serviceBaseUrl: string;
  legacyEndpoints: Record<string, string>;
  sources: Record<MusicSourceId, SourceConfig>;
  qualityOverrides?: MusicQualityOverrides;
  linkCache?: MusicLinkCachePolicy;
  kuwo: KuwoConfig;
};

const MINUTES_PER_DAY = 24 * 60;
export const MUSIC_LINK_CACHE_MAX_MINUTES = 30 * MINUTES_PER_DAY;
export const PERSISTENT_MUSIC_LINK_DEFAULT_MINUTES = 12 * 60;

export type MusicLinkCachePolicy = {
  memoryEnabled?: boolean;
  memoryMaxEntries?: number;
  memoryMaxSizeMB?: number;
  memoryCleanupIntervalSeconds?: number;
  redisSoftMaxEntries?: number;
  defaultMinutes: number;
  kgRefreshMinutes: number;
  sourceMinutes: Partial<Record<MusicSourceId, number>>;
  probeEnabled: boolean;
  kgDfid: string;
};

export function defaultMusicLinkCache(): MusicLinkCachePolicy {
  return {
    memoryEnabled: true,
    memoryMaxEntries: 3000,
    memoryMaxSizeMB: 32,
    memoryCleanupIntervalSeconds: 60,
    redisSoftMaxEntries: 0,
    defaultMinutes: 10,
    kgRefreshMinutes: PERSISTENT_MUSIC_LINK_DEFAULT_MINUTES,
    sourceMinutes: { wy: 15 },
    probeEnabled: true,
    kgDfid: "",
  };
}

function convertLegacyKgRefreshDays(days: number): number {
  return Math.min(days * MINUTES_PER_DAY, MUSIC_LINK_CACHE_MAX_MINUTES);
}

export type PublicMusicSources = {
  apiRouteMode?: MusicApiRouteMode;
  apiRouteRevision?: number;
  sources: Record<MusicSourceId, {
    enabled: boolean;
    trial: boolean;
    trialLabel?: string;
    capabilities: MusicCapability[];
    serviceBaseUrl?: string;
  }>;
  qualities: Record<MusicSourceId | "cloud", readonly MusicQualityTier[]>;
  kuwo: KuwoConfig;
};

export class MusicSourcesValidationError extends Error {}

function sourceMap<T>(resolve: (id: MusicSourceId) => T): Record<MusicSourceId, T> {
  return Object.fromEntries(MUSIC_SOURCE_IDS.map(id => [id, resolve(id)])) as Record<MusicSourceId, T>;
}

export function isMusicSourceId(id: string): id is MusicSourceId {
  return MUSIC_SOURCE_IDS.some(source => source === id);
}

export function musicSourceTrustedEndpoints(endpoints: Record<string, string>): string[] {
  return ["auth", "music", "stream", "account"].map(key => endpoints[key] ?? "");
}

function newTrialSource(): SourceConfig {
  return { enabled: false, trial: true, disabledCapabilities: [] };
}

export function restoreMusicSourceDefaults(config: MusicSourcesConfig): MusicSourcesConfig {
  config.apiRouteMode = config.apiRouteMode === "proxy" ? "proxy" : "direct";
  config.apiRouteRevision = Number.isSafeInteger(config.apiRouteRevision) && (config.apiRouteRevision ?? -1) >= 0 ? config.apiRouteRevision : 0;
  for (const id of STANDALONE_SERVICE_SOURCES) config.sources[id] ??= newTrialSource();
  for (const id of MATRIX_ONLY_SOURCES) config.sources[id] ??= newTrialSource();
  config.sources.cloud ??= { enabled: true, trial: false, disabledCapabilities: [] };
  config.sources = sourceMap(id => config.sources[id]);
  delete config.qualityOverrides?.["yt:standard"];
  config.sources.cloud = {
    enabled: true,
    trial: false,
    disabledCapabilities: config.sources.cloud.disabledCapabilities.filter(cap => cap === "download"),
  };
  // 能力矩阵仅保留下载控制，自动清理历史残留的非下载禁用开关。
  for (const id of MUSIC_SOURCE_IDS) {
    if (id === "cloud") continue;
    const canDownload = MUSIC_SOURCE_CAPABILITIES[id].includes("download");
    config.sources[id].disabledCapabilities = canDownload
      ? config.sources[id].disabledCapabilities.filter(cap => cap === "download")
      : [];
  }
  const storedPolicy = config.linkCache as (Partial<MusicLinkCachePolicy> & { kgRefreshDays?: number }) | undefined;
  const defaults = defaultMusicLinkCache();
  config.linkCache = {
    memoryEnabled: storedPolicy?.memoryEnabled ?? defaults.memoryEnabled,
    memoryMaxEntries: storedPolicy?.memoryMaxEntries ?? defaults.memoryMaxEntries,
    memoryMaxSizeMB: storedPolicy?.memoryMaxSizeMB ?? defaults.memoryMaxSizeMB,
    memoryCleanupIntervalSeconds: storedPolicy?.memoryCleanupIntervalSeconds ?? defaults.memoryCleanupIntervalSeconds,
    redisSoftMaxEntries: storedPolicy?.redisSoftMaxEntries ?? defaults.redisSoftMaxEntries,
    defaultMinutes: storedPolicy?.defaultMinutes ?? defaults.defaultMinutes,
    kgRefreshMinutes: storedPolicy?.kgRefreshMinutes ?? (storedPolicy?.kgRefreshDays === undefined
      ? defaults.kgRefreshMinutes
      : convertLegacyKgRefreshDays(storedPolicy.kgRefreshDays)),
    sourceMinutes: Object.fromEntries(Object.entries(storedPolicy?.sourceMinutes ?? defaults.sourceMinutes)
      .filter(([id]) => isMusicSourceId(id))),
    probeEnabled: storedPolicy?.probeEnabled ?? defaults.probeEnabled,
    kgDfid: storedPolicy?.kgDfid ?? defaults.kgDfid,
  };
  // 旧版只启用 W 时，由试运行开关隐式关闭了 WN。
  if (config.kuwo.playbackRoute === "legacy" && config.kuwo.legacySearch) {
    config.kuwo.musicServiceSearch = true;
  }
  config.kuwo.playbackRoute = "music-service";
  return config;
}

export function migrateMusicSources(endpoints: Record<string, string>, legacy: MusicServiceConfig): MusicSourcesConfig {
  const enabled = new Set<string>(legacy.enabledSources);
  return {
    apiRouteMode: "direct",
    apiRouteRevision: 0,
    serviceBaseUrl: endpoints.msBaseUrl ?? "",
    linkCache: defaultMusicLinkCache(),
    legacyEndpoints: { ...defaultLegacyEndpoints, ...Object.fromEntries(Object.entries(endpoints).filter(([key, value]) =>
      key !== "msBaseUrl" && MUSIC_ENDPOINT_KEYS.has(key) && value.trim())) },
    sources: sourceMap(id => id === "kg" || id === "wy" || id === "kw" || id === "cloud"
      ? { enabled: true, trial: false, disabledCapabilities: [] }
      : { ...newTrialSource(), enabled: enabled.has(id) }),
    kuwo: {
      legacySearch: true,
      musicServiceSearch: true,
      playbackRoute: "music-service",
    },
  };
}

export function effectiveMusicSources(config: MusicSourcesConfig): PublicMusicSources {
  const qualities = effectiveMusicQualityCatalog(config.qualityOverrides);
  const sources = sourceMap(id => {
    const source = config.sources[id];
    if (id === "kg-lite") {
      // 酷狗概念版必须使用独立地址，禁止回退公共 music-service 地址。
      const serviceBaseUrl = source.serviceBaseUrl?.trim() || undefined;
      const enabled = source.enabled && Boolean(serviceBaseUrl);
      const capabilities = enabled ? MUSIC_SOURCE_CAPABILITIES[id].filter(
        capability => !source.disabledCapabilities.includes(capability),
      ) : [];
      return { enabled, trial: source.trial, trialLabel: source.trialLabel, capabilities, serviceBaseUrl };
    }
    const usesService = id !== "kg" && id !== "wy" && id !== "cloud";
    const serviceBaseUrl = usesService ? source.serviceBaseUrl || config.serviceBaseUrl : undefined;
    const onlyService = usesService && id !== "kw";
    const enabled = source.enabled && (!onlyService || Boolean(serviceBaseUrl));
    const capabilities = enabled ? MUSIC_SOURCE_CAPABILITIES[id].filter(capability =>
      (capability !== "download" || !source.disabledCapabilities.includes("download")) &&
      (id !== "kw" || Boolean(serviceBaseUrl) || !(["play", "quality", "download", "lyrics"].includes(capability) || (capability.startsWith("playlist") && capability !== "playlist")))) : [];
    return { enabled, trial: source.trial, trialLabel: source.trialLabel, capabilities, serviceBaseUrl: serviceBaseUrl || undefined };
  });
  return {
    apiRouteMode: config.apiRouteMode === "proxy" ? "proxy" : "direct",
    apiRouteRevision: config.apiRouteRevision ?? 0,
    sources,
    qualities,
    kuwo: {
      legacySearch: config.kuwo.legacySearch,
      musicServiceSearch: config.kuwo.musicServiceSearch && Boolean(sources.kw.serviceBaseUrl),
      playbackRoute: "music-service",
    },
  };
}

export function projectMusicEndpoints(config: MusicSourcesConfig, endpoints: Record<string, string>): Record<string, string> {
  return {
    ...Object.fromEntries(Object.entries(endpoints).filter(([key]) => !MUSIC_ENDPOINT_KEYS.has(key))),
    ...defaultLegacyEndpoints,
    ...Object.fromEntries(Object.entries(config.legacyEndpoints).filter(([, url]) => url.trim())),
    msBaseUrl: config.serviceBaseUrl,
  };
}

export function projectLegacyMusicConfig(config: MusicSourcesConfig): MusicServiceConfig {
  const effective = effectiveMusicSources(config);
  if (!config.serviceBaseUrl) return { enabledSources: [] };
  return { enabledSources: MUSIC_SERVICE_SOURCES.filter(id => {
    const source = effective.sources[id];
    if (!source.capabilities.includes("search") || !source.capabilities.includes("play")) return false;
    if (id === "kw") return effective.kuwo.musicServiceSearch;
    return true;
  }) };
}

export function applyLegacyMusicChanges(
  config: MusicSourcesConfig,
  endpoints?: Record<string, string>,
  legacy?: MusicServiceConfig,
): MusicSourcesConfig {
  const current = projectMusicEndpoints(config, {});
  const next = structuredClone(config);
  for (const key of MUSIC_LEGACY_ENDPOINTS) {
    if (endpoints?.[key] !== undefined && endpoints[key] !== current[key]) {
      next.legacyEndpoints[key] = endpoints[key];
    }
  }
  if (endpoints?.msBaseUrl !== undefined) next.serviceBaseUrl = endpoints.msBaseUrl;
  if (legacy) {
    const projected = projectLegacyMusicConfig(config).enabledSources;
    for (const id of MUSIC_SERVICE_SOURCES) {
      const enabled = legacy.enabledSources.includes(id);
      if (enabled === projected.includes(id)) continue;
      if (id === "kw") {
        next.kuwo.musicServiceSearch = enabled;
      } else {
        next.sources[id].enabled = enabled;
      }
    }
  }
  return next;
}

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    throw new MusicSourcesValidationError("音源配置必须是对象");
  }
  return value as Record<string, unknown>;
}

function normalizeQualityOverrides(input: unknown): MusicQualityOverrides | undefined {
  const defaults = Object.values(MUSIC_QUALITY_CATALOG).flat();
  const overrides: MusicQualityOverrides = {};
  for (const [key, raw] of Object.entries(record(input))) {
    const entry = defaults.find(tier => tier.key === key);
    const custom = entry ? undefined : parseCustomMusicQualitySlot(key);
    if (!entry && !custom) throw new MusicSourcesValidationError(`未知音质档位 ${key}`);
    const override = record(raw);
    if (Object.keys(override).some(field => field !== "label" && field !== "value")) {
      throw new MusicSourcesValidationError(`${key} 仅支持修改显示名称和取值`);
    }
    const label = override.label === undefined ? entry?.label ?? ""
      : typeof override.label === "string" ? override.label.trim() : "";
    const value = override.value === undefined ? entry?.value ?? ""
      : typeof override.value === "string" ? override.value.trim() : "";
    if (custom && !label && !value && [override.label, override.value].every(field =>
      field === undefined || typeof field === "string")) continue;
    if (!label || label.length > 32 || /[\x00-\x1F\x7F]/.test(label)) {
      throw new MusicSourcesValidationError(`${key} 显示名称须为 1 到 32 个字符的单行文本`);
    }
    if (!/^[a-z0-9_]{1,32}$/.test(value)
      || (value !== entry?.value && ((entry && !isMusicQualityValueEditable(entry)) || value === "preview"))
      || ((key.startsWith("wy-br:") || custom?.row === "wy-br")
        && (!/^[1-9]\d*$/.test(value) || Number(value) > 2147483647))
      || ((key.startsWith("wy-level:") || custom?.row === "wy-level") && !/^[a-z]/.test(value))
      || ((key.startsWith("qq:") || custom?.row === "qq") && !QQ_QUALITY_PRESET_MAP.has(value))
      || ((key.startsWith("kg-lite:") || custom?.row === "kg-lite") && !KG_LITE_QUALITY_VALUE_SET.has(value))) {
      throw new MusicSourcesValidationError(`${key} 音质取值无效`);
    }
    if (label !== entry?.label || value !== entry?.value) {
      overrides[key] = {
        ...(label === entry?.label ? {} : { label }),
        ...(value === entry?.value ? {} : { value }),
      };
    }
  }
  for (const [source, tiers] of Object.entries(effectiveMusicQualityCatalog(overrides))) {
    if (new Set(tiers.map(tier => tier.key)).size !== tiers.length) {
      throw new MusicSourcesValidationError(`${source} 音质取值重复`);
    }
  }
  return Object.keys(overrides).length ? overrides : undefined;
}

export function normalizeMusicSources(input: unknown, previous: MusicSourcesConfig, _trustedEndpoints: string[] = []): MusicSourcesConfig {
  const body = record(input);
  const sources = record(body.sources);
  const legacy = record(body.legacyEndpoints);
  const kuwo = record(body.kuwo);
  const route = KUWO_ROUTES.find(value => value === kuwo.playbackRoute);
  if (!route || typeof kuwo.legacySearch !== "boolean" || typeof kuwo.musicServiceSearch !== "boolean") {
    throw new MusicSourcesValidationError("酷我搜索开关或取链路由无效");
  }
  if (Object.keys(sources).some(id => !isMusicSourceId(id)) ||
    Object.keys(legacy).some(key => !MUSIC_LEGACY_ENDPOINTS.some(field => field === key))) {
    throw new MusicSourcesValidationError("存在未知音源或端点");
  }

  function address(value: unknown, field: string, old?: string): string {
    if (typeof value !== "string") throw new MusicSourcesValidationError(`${field} 地址必须是字符串`);
    const url = value.trim();
    if (!url || url === old) return url;
    if (!isMusicServiceBaseUrl(url)) {
      throw new MusicSourcesValidationError(`${field} 必须使用有效的 HTTPS 地址`);
    }
    return url;
  }
  const qualityOverrides = body.qualityOverrides === undefined
    ? previous.qualityOverrides : normalizeQualityOverrides(body.qualityOverrides);
  const previousMode = previous.apiRouteMode === "proxy" ? "proxy" : "direct";
  const mode = body.apiRouteMode === undefined ? previousMode : body.apiRouteMode;
  if (mode !== "direct" && mode !== "proxy") throw new MusicSourcesValidationError("音乐接口路由模式无效");
  const previousRevision = previous.apiRouteRevision ?? 0;
  const config: MusicSourcesConfig = {
    apiRouteMode: mode,
    apiRouteRevision: previousRevision + Number(mode !== previousMode),
    ...(qualityOverrides === undefined ? {} : { qualityOverrides }),
    linkCache: body.linkCache === undefined
      ? previous.linkCache ?? defaultMusicLinkCache()
      : normalizeLinkCache(body.linkCache, previous.linkCache ?? defaultMusicLinkCache()),
    serviceBaseUrl: address(body.serviceBaseUrl, "公共 music-service", previous.serviceBaseUrl),
    legacyEndpoints: { ...defaultLegacyEndpoints, ...Object.fromEntries(Object.entries(legacy).flatMap(([key, value]) => {
      const url = address(value, key, previous.legacyEndpoints[key]);
      return url ? [[key, url]] : [];
    })) },
    sources: sourceMap(id => {
      if (id === "cloud") {
        const raw = Object.prototype.hasOwnProperty.call(sources, id) ? record(sources[id]) : previous.sources.cloud;
        const disabled = raw.disabledCapabilities;
        if (!Array.isArray(disabled) || disabled.some(value => value !== "download")) {
          throw new MusicSourcesValidationError("网盘仅支持下载开关控制");
        }
        return { enabled: true, trial: false, disabledCapabilities: disabled.includes("download") ? ["download"] : [] };
      }
      if (!Object.prototype.hasOwnProperty.call(sources, id) &&
        (MATRIX_ONLY_SOURCES.some(source => source === id) || STANDALONE_SERVICE_SOURCES.some(source => source === id))) {
        return previous.sources[id];
      }
      const source = record(sources[id]);
      const disabled = source.disabledCapabilities;
      const supportsDownload = MUSIC_SOURCE_CAPABILITIES[id].includes("download");
      if (typeof source.enabled !== "boolean" || typeof source.trial !== "boolean" || !Array.isArray(disabled) ||
          disabled.some(value => value !== "download" || !supportsDownload)) {
        throw new MusicSourcesValidationError(`${id} 开关或能力配置无效`);
      }
      if ((id === "kg" || id === "wy") && source.serviceBaseUrl) {
        throw new MusicSourcesValidationError(`${id} 请配置现有适配器端点`);
      }
      let trialLabel = previous.sources[id].trialLabel;
      if (source.trialLabel !== undefined) {
        if (typeof source.trialLabel !== "string" || source.trialLabel.trim().length > MUSIC_TRIAL_LABEL_MAX_LENGTH ||
          /[\x00-\x1F\x7F]/.test(source.trialLabel)) {
          throw new MusicSourcesValidationError(`${id} 试运行标签文案须为单行且不超过 ${MUSIC_TRIAL_LABEL_MAX_LENGTH} 字符`);
        }
        trialLabel = source.trialLabel.trim() || undefined;
      }
      return {
        enabled: source.enabled,
        trial: source.trial,
        ...(trialLabel === undefined ? {} : { trialLabel }),
        disabledCapabilities: supportsDownload && disabled.includes("download") ? ["download"] : [],
        ...(source.serviceBaseUrl === undefined ? {} : {
          serviceBaseUrl: address(source.serviceBaseUrl, id, previous.sources[id].serviceBaseUrl) || undefined,
        }),
      };
    }),
    kuwo: { legacySearch: kuwo.legacySearch, musicServiceSearch: kuwo.musicServiceSearch, playbackRoute: "music-service" },
  };
  validateMusicSourceRoutes(config);
  return config;
}

function normalizeLinkCache(input: unknown, previous: MusicLinkCachePolicy): MusicLinkCachePolicy {
  const policy = record(input);
  const sources = record(policy.sourceMinutes);
  const boundedInteger = (value: unknown, max: number, label: string) => {
    if (typeof value !== "number" || !Number.isInteger(value) || value < 1 || value > max) {
      throw new MusicSourcesValidationError(`${label}必须为 1 到 ${max} 之间的整数`);
    }
    return value;
  };
  const sourceMinutes: MusicLinkCachePolicy["sourceMinutes"] = {};
  for (const [id, minutes] of Object.entries(sources)) {
    if ((id !== "cloud" && !isMusicSourceId(id)) || id === "kg") throw new MusicSourcesValidationError("取链缓存含无效音源");
    sourceMinutes[id] = boundedInteger(minutes, MUSIC_LINK_CACHE_MAX_MINUTES, `${id} 缓存分钟数`);
  }
  const probeEnabled = policy.probeEnabled === undefined ? previous.probeEnabled ?? true : policy.probeEnabled;
  if (typeof probeEnabled !== 'boolean') throw new MusicSourcesValidationError('取链探测必须为布尔值');
  const kgDfid = policy.kgDfid === undefined ? previous.kgDfid : policy.kgDfid;
  if (typeof kgDfid !== "string" || (kgDfid.trim() && !/^[a-zA-Z0-9_-]{1,64}$/.test(kgDfid.trim()))) throw new MusicSourcesValidationError("酷狗 DFID 格式无效");
  const kgRefreshMinutes = policy.kgRefreshMinutes !== undefined
    ? boundedInteger(policy.kgRefreshMinutes, MUSIC_LINK_CACHE_MAX_MINUTES, "酷狗缓存分钟数")
    : policy.kgRefreshDays !== undefined
      ? convertLegacyKgRefreshDays(boundedInteger(policy.kgRefreshDays, 90, "旧版酷狗刷新天数"))
      : previous.kgRefreshMinutes;
  const memoryEnabled = policy.memoryEnabled ?? previous.memoryEnabled ?? true;
  if (typeof memoryEnabled !== "boolean") throw new MusicSourcesValidationError("内存缓存开关无效");
  const redisSoftMaxEntries = policy.redisSoftMaxEntries ?? previous.redisSoftMaxEntries ?? 0;
  if (typeof redisSoftMaxEntries !== "number" || !Number.isSafeInteger(redisSoftMaxEntries) || redisSoftMaxEntries < 0 || redisSoftMaxEntries > 50000) throw new MusicSourcesValidationError("Redis 业务键软上限必须为 0 到 50000 的整数");
  return {
    redisSoftMaxEntries,
    memoryEnabled,
    memoryMaxEntries: boundedInteger(policy.memoryMaxEntries ?? previous.memoryMaxEntries ?? 3000, 100000, "内存条数上限"),
    memoryMaxSizeMB: boundedInteger(policy.memoryMaxSizeMB ?? previous.memoryMaxSizeMB ?? 32, 512, "内存容量上限"),
    memoryCleanupIntervalSeconds: boundedInteger(policy.memoryCleanupIntervalSeconds ?? previous.memoryCleanupIntervalSeconds ?? 60, 3600, "清理间隔"),
    probeEnabled, kgDfid: kgDfid.trim(),
    defaultMinutes: boundedInteger(policy.defaultMinutes, MUSIC_LINK_CACHE_MAX_MINUTES, "默认缓存分钟数"),
    kgRefreshMinutes,
    sourceMinutes,
  };
}

export function validateMusicSourceRoutes(config: MusicSourcesConfig): void {
  for (const id of STANDALONE_SERVICE_SOURCES) {
    if (!config.sources[id].enabled) continue;
    if (!config.sources[id].serviceBaseUrl?.trim()) {
      throw new MusicSourcesValidationError(`${id} 启用前请填写独立服务地址`);
    }
  }
  for (const id of MANAGED_SERVICE_SOURCES) {
    if (!config.sources[id].enabled) continue;
    if (id === "kw") continue;
    if (!(config.sources[id].serviceBaseUrl || config.serviceBaseUrl)) {
      throw new MusicSourcesValidationError(`${id} 启用 music-service 路由前请填写服务地址`);
    }
  }
}
