export const musicSourceIds = ["kg", "kg-lite", "wy", "kw", "qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "spotify", "jamendo", "joox", "cloud"] as const;
export type MusicSourceId = typeof musicSourceIds[number];

export const musicSourceNames: Record<MusicSourceId, string> = {
  kg: "酷狗", "kg-lite": "酷狗概念版", wy: "网易云音乐", kw: "酷我", qq: "QQ 音乐", soda: "汽水音乐", migu: "咪咕音乐",
  qianqian: "千千音乐", fivesing: "5sing", bilibili: "哔哩哔哩", apple: "Apple Music", spotify: "Spotify", jamendo: "Jamendo", joox: "JOOX", cloud: "网盘",
};

export const downloadSourceOptions = [
  { value: "all", label: "全部音源" },
  ...musicSourceIds.filter(value => value !== "apple" && value !== "spotify" && value !== "kg-lite")
    .map(value => ({ value, label: musicSourceNames[value] })),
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
  lyrics: "歌词", favorite: "收藏", playlist: "歌单", share: "歌单分享",
  playlistSearch: "在线歌单搜索", playlistTracks: "在线歌单曲目", playlistParse: "在线歌单解析",
  playlistRecommended: "在线歌单推荐", playlistCategories: "在线歌单分类", playlistCategory: "分类歌单列表", accountLogin: "个人账号登录",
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
  "kg", "kg-lite", "wy-br", "wy-level", "kw", "qq", "soda", "migu",
  "qianqian", "fivesing", "bilibili", "apple", "spotify", "jamendo", "joox", "cloud",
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

export type QqQualityPreset = {
  fileType: number;
  value: string;
  label: string;
  prefix: string;
  ext: string;
  sizeField: string;
  rank: number;
  spatial: boolean;
};

export type MusicSourcesConfig = {
  apiRouteMode?: "direct" | "proxy";
  apiRouteRevision?: number;
  serviceBaseUrl: string;
  legacyEndpoints: Record<string, string>;
  sources: Record<MusicSourceId, MusicSourceConfig>;
  qualityOverrides?: MusicQualityOverrides;
  linkCache?: MusicLinkCachePolicy;
  kuwo: { legacySearch: boolean; musicServiceSearch: boolean; playbackRoute: "legacy" | "prefer-music-service" | "music-service" };
};
export type MusicLinkCachePolicy = {
  memoryEnabled?: boolean;
  memoryMaxEntries?: number;
  memoryMaxSizeMB?: number;
  memoryCleanupIntervalSeconds?: number;
  redisSoftMaxEntries?: number;
  defaultMinutes: number;
  kgRefreshMinutes: number;
  sourceMinutes: Partial<Record<MusicSourceId | "cloud", number>>;
  probeEnabled?: boolean;
  kgDfid: string;
};
export type MusicSourcesResponse = {
  config: MusicSourcesConfig;
  revision: string;
  supported: Record<MusicSourceId, MusicCapability[]>;
  qualityDefaults?: MusicQualityDefaults;
  qqQualityPresets?: QqQualityPreset[];
};
