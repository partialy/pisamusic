export const musicSourceIds = ["kg", "wy", "kw", "qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "spotify"] as const;
export type MusicSourceId = typeof musicSourceIds[number];

export const musicSourceNames: Record<MusicSourceId, string> = {
  kg: "酷狗", wy: "网易云音乐", kw: "酷我", qq: "QQ 音乐", soda: "汽水音乐", migu: "咪咕音乐",
  qianqian: "千千音乐", fivesing: "5sing", bilibili: "哔哩哔哩", apple: "Apple Music", spotify: "Spotify",
};

export const downloadSourceOptions = [
  { value: "all", label: "全部音源" },
  ...musicSourceIds.filter(value => value !== "apple" && value !== "spotify")
    .map(value => ({ value, label: musicSourceNames[value] })),
  { value: "cloud", label: "网盘" },
];
export const musicEndpointKeys = [
  "kgBaseUrl", "wyBaseUrl", "kwBaseUrl", "proxyBaseUrl", "kgSongUrl", "wySongUrl", "wySongUrlV1",
  "kgProxyUrl", "wyProxyUrl", "kwProxyUrl",
] as const;
const managedEndpoints: ReadonlySet<string> = new Set([...musicEndpointKeys, "msBaseUrl"]);

export function generalEndpoints(endpoints: Record<string, string>) {
  return Object.fromEntries(Object.entries(endpoints).filter(([key]) => !managedEndpoints.has(key)));
}

export const musicCapabilityLabels = {
  search: "单曲搜索", play: "播放", quality: "选音质", download: "下载",
  lyrics: "歌词", favorite: "收藏", playlist: "歌单", share: "分享",
};
export type MusicCapability = keyof typeof musicCapabilityLabels;
export type MusicSourceConfig = {
  enabled: boolean;
  trial: boolean;
  trialLabel?: string;
  disabledCapabilities: MusicCapability[];
  serviceBaseUrl?: string;
};
export type MusicQualitySourceId = MusicSourceId | "cloud";
export const musicQualityRowIds = [
  "kg", "wy-br", "wy-level", "kw", "qq", "soda", "migu",
  "qianqian", "fivesing", "bilibili", "apple", "spotify", "cloud",
] as const;
export type MusicQualityRowId = typeof musicQualityRowIds[number];
export type MusicQualityOverride = { label?: string; value?: string };
export type MusicQualityOverrides = Record<string, MusicQualityOverride>;
export type MusicQualitySlot = {
  key: string;
  label: string;
  value: string;
  valueEditable: boolean;
};
export type MusicQualityDefaults = Partial<Record<MusicQualityRowId, MusicQualitySlot[]>>;

export type MusicSourcesConfig = {
  serviceBaseUrl: string;
  legacyEndpoints: Record<string, string>;
  sources: Record<MusicSourceId, MusicSourceConfig>;
  qualityOverrides?: MusicQualityOverrides;
  linkCache?: MusicLinkCachePolicy;
  kuwo: { legacySearch: boolean; musicServiceSearch: boolean; playbackRoute: "legacy" | "prefer-music-service" | "music-service" };
};
export type MusicLinkCachePolicy = {
  defaultMinutes: number;
  kgRefreshDays: number;
  sourceMinutes: Partial<Record<MusicSourceId | "cloud", number>>;
};
type MusicLinkCacheCounts = {
  requests: number;
  hits: number;
  misses: number;
  hitRate: number | null;
};
export type MusicLinkCacheTopRow = MusicLinkCacheCounts & {
  key: string;
  source: MusicSourceId | "cloud";
  songId: string;
  variant: "quality" | "br" | "level";
  quality: string;
};
export type MusicLinkCacheStats = MusicLinkCacheCounts & { top: MusicLinkCacheTopRow[] };
export type MusicSourcesResponse = {
  config: MusicSourcesConfig;
  revision: string;
  supported: Record<MusicSourceId, MusicCapability[]>;
  qualityDefaults?: MusicQualityDefaults;
};
