import { isMusicServiceBaseUrl, MUSIC_SERVICE_SOURCES, type MusicServiceConfig } from "./musicServiceConfig";
import {
  effectiveMusicQualityCatalog, isMusicQualityValueEditable, MUSIC_QUALITY_CATALOG, parseCustomMusicQualitySlot,
  type MusicQualityOverrides, type MusicQualityTier,
} from "./musicQualityCatalog";

const MATRIX_ONLY_SOURCES = ["qianqian", "fivesing", "bilibili", "apple", "spotify", "jamendo", "joox"] as const;
const MANAGED_SERVICE_SOURCES = [...MUSIC_SERVICE_SOURCES, ...MATRIX_ONLY_SOURCES] as const;
export const MUSIC_SOURCE_IDS = ["kg", "wy", ...MANAGED_SERVICE_SOURCES, "cloud"] as const;
export type MusicSourceId = typeof MUSIC_SOURCE_IDS[number];
export const MUSIC_CAPABILITIES = ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended", "playlistCategories", "playlistCategory", "accountLogin"] as const;
export type MusicCapability = typeof MUSIC_CAPABILITIES[number];

const stable = ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share"] as const;
export const MUSIC_SOURCE_CAPABILITIES: Record<MusicSourceId, readonly MusicCapability[]> = {
  kg: [...stable, "playlistCategories", "playlistCategory"],
  wy: [...stable, "playlistCategories", "playlistCategory"],
  kw: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share", "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended"],
  qq: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse", "playlistRecommended", "playlistCategories", "playlistCategory", "accountLogin"],
  soda: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse"],
  migu: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse"],
  qianqian: ["search", "play", "quality", "download", "favorite", "playlist", "playlistTracks", "playlistParse"],
  fivesing: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "playlistParse"],
  bilibili: ["search", "play", "quality", "download", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse"],
  apple: ["search", "play", "quality", "favorite", "playlist", "playlistSearch", "playlistTracks", "playlistParse"],
  spotify: [],
  jamendo: ["search", "play", "quality", "download", "favorite", "playlist", "playlistTracks", "playlistParse"],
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

export type MusicSourcesConfig = {
  serviceBaseUrl: string;
  legacyEndpoints: Record<string, string>;
  sources: Record<MusicSourceId, SourceConfig>;
  qualityOverrides?: MusicQualityOverrides;
  linkCache?: MusicLinkCachePolicy;
  kuwo: KuwoConfig;
};

export type MusicLinkCachePolicy = {
  defaultMinutes: number;
  kgRefreshDays: number;
  sourceMinutes: Partial<Record<MusicSourceId | "cloud", number>>;
  kgPersistence: boolean;
  probeEnabled: boolean;
  kgDfid: string;
  mediaHosts: string[];
};

export function defaultMusicLinkCache(): MusicLinkCachePolicy {
  return { defaultMinutes: 10, kgRefreshDays: 7, sourceMinutes: { wy: 15 }, kgPersistence: true, probeEnabled: true, kgDfid: "", mediaHosts: [] };
}

export type PublicMusicSources = {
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
  for (const id of MATRIX_ONLY_SOURCES) config.sources[id] ??= newTrialSource();
  config.sources.cloud ??= { enabled: true, trial: false, disabledCapabilities: [] };
  config.sources.cloud = { enabled: true, trial: false, disabledCapabilities: config.sources.cloud.disabledCapabilities.filter(cap => cap === "play" || cap === "download") };
  // Remove obsolete category switches without changing unrelated settings.
  for (const id of MUSIC_SOURCE_IDS) {
    if (id !== "kg" && id !== "wy" && id !== "qq") {
      config.sources[id].disabledCapabilities = config.sources[id].disabledCapabilities.filter(cap => cap !== "playlistCategories" && cap !== "playlistCategory");
    }
  }
  config.linkCache = { ...defaultMusicLinkCache(), ...config.linkCache };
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
    const usesService = id !== "kg" && id !== "wy" && id !== "cloud";
    const serviceBaseUrl = usesService ? source.serviceBaseUrl || config.serviceBaseUrl : undefined;
    const onlyService = usesService && id !== "kw";
    const enabled = source.enabled && (!onlyService || Boolean(serviceBaseUrl));
    const capabilities = enabled ? MUSIC_SOURCE_CAPABILITIES[id].filter(capability =>
      !source.disabledCapabilities.includes(capability) &&
      (id !== "qq" || capability !== "quality" || qualities.qq.length > 1) &&
      (id !== "kw" || Boolean(serviceBaseUrl) || !(["play", "quality", "download", "lyrics"].includes(capability) || (capability.startsWith("playlist") && capability !== "playlist")))) : [];
    return { enabled, trial: source.trial, trialLabel: source.trialLabel, capabilities, serviceBaseUrl: serviceBaseUrl || undefined };
  });
  return {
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
      || ((key.startsWith("wy-level:") || custom?.row === "wy-level") && !/^[a-z]/.test(value))) {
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

export function normalizeMusicSources(input: unknown, previous: MusicSourcesConfig, trustedEndpoints: string[]): MusicSourcesConfig {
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

  const trustedOrigins = new Set(["https://gateway.partialy.cn"]);
  for (const value of [...trustedEndpoints, ...(process.env.MUSIC_SOURCE_GATEWAY_ORIGINS ?? "").split(",")]) {
    if (isMusicServiceBaseUrl(value.trim())) trustedOrigins.add(new URL(value.trim()).origin);
  }
  function address(value: unknown, field: string, old?: string): string {
    if (typeof value !== "string") throw new MusicSourcesValidationError(`${field} 地址必须是字符串`);
    const url = value.trim();
    if (!url || url === old) return url;
    if (!isMusicServiceBaseUrl(url) || !trustedOrigins.has(new URL(url).origin)) {
      throw new MusicSourcesValidationError(`${field} 必须使用已信任的 HTTPS 网关地址`);
    }
    return url;
  }
  const qualityOverrides = body.qualityOverrides === undefined
    ? previous.qualityOverrides : normalizeQualityOverrides(body.qualityOverrides);
  const config: MusicSourcesConfig = {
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
        if (!Array.isArray(disabled) || disabled.some(value => value !== "play" && value !== "download")) throw new MusicSourcesValidationError("网盘仅支持播放和下载控制");
        return { enabled: true, trial: false, disabledCapabilities: MUSIC_SOURCE_CAPABILITIES.cloud.filter(capability => disabled.includes(capability)) };
      }
      if (!Object.prototype.hasOwnProperty.call(sources, id) && MATRIX_ONLY_SOURCES.some(source => source === id)) {
        return previous.sources[id];
      }
      const source = record(sources[id]);
      const disabled = source.disabledCapabilities;
      if (typeof source.enabled !== "boolean" || typeof source.trial !== "boolean" || !Array.isArray(disabled) ||
          disabled.some(value => !MUSIC_SOURCE_CAPABILITIES[id].some(capability => capability === value))) {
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
        disabledCapabilities: MUSIC_SOURCE_CAPABILITIES[id].filter(capability => disabled.includes(capability)),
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

export function normalizeMusicMediaHost(value: unknown): string | undefined {
  if (typeof value !== "string") return;
  const host = value.trim().toLowerCase();
  if (host.length > 253 || !/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$/.test(host)) return;
  if (!/[a-z]/.test(host.slice(host.lastIndexOf(".") + 1)) || /(?:^|\.)(?:localhost|local|internal|home|lan|test|invalid|example|onion)$/.test(host)) return;
  return host;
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
    sourceMinutes[id] = boundedInteger(minutes, 1440, `${id} 缓存分钟数`);
  }
  const probeEnabled = policy.probeEnabled === undefined ? previous.probeEnabled ?? true : policy.probeEnabled;
  if (typeof probeEnabled !== 'boolean') throw new MusicSourcesValidationError('取链探测必须为布尔值');
  const kgPersistence = policy.kgPersistence === undefined ? previous.kgPersistence : policy.kgPersistence;
  const kgDfid = policy.kgDfid === undefined ? previous.kgDfid : policy.kgDfid;
  const mediaHosts = policy.mediaHosts === undefined ? previous.mediaHosts : policy.mediaHosts;
  if (typeof kgPersistence !== "boolean") throw new MusicSourcesValidationError("酷狗持久化缓存必须为布尔值");
  if (typeof kgDfid !== "string" || (kgDfid.trim() && !/^[a-zA-Z0-9_-]{1,64}$/.test(kgDfid.trim()))) throw new MusicSourcesValidationError("酷狗 DFID 格式无效");
  if (!Array.isArray(mediaHosts) || mediaHosts.length > 100 || mediaHosts.some(host => !normalizeMusicMediaHost(host))) throw new MusicSourcesValidationError("可信媒体主机必须为合法域名，最多100项");
  return {
    kgPersistence, probeEnabled, kgDfid: kgDfid.trim(), mediaHosts: [...new Set(mediaHosts.map(host => normalizeMusicMediaHost(host)!))],
    defaultMinutes: boundedInteger(policy.defaultMinutes, 1440, "默认缓存分钟数"),
    kgRefreshDays: boundedInteger(policy.kgRefreshDays, 90, "酷狗刷新天数"),
    sourceMinutes,
  };
}

export function validateMusicSourceRoutes(config: MusicSourcesConfig): void {
  for (const id of MANAGED_SERVICE_SOURCES) {
    if (!config.sources[id].enabled) continue;
    if (id === "kw") continue;
    if (!(config.sources[id].serviceBaseUrl || config.serviceBaseUrl)) {
      throw new MusicSourcesValidationError(`${id} 启用 music-service 路由前请填写服务地址`);
    }
  }
}
