export const musicSourceIds = ["kg", "wy", "kw", "qq", "soda", "migu", "qianqian", "fivesing"] as const;
export type MusicSourceId = typeof musicSourceIds[number];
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
export type MusicSourceConfig = { enabled: boolean; trial: boolean; disabledCapabilities: MusicCapability[]; serviceBaseUrl?: string };
export type MusicSourcesConfig = {
  serviceBaseUrl: string;
  legacyEndpoints: Record<string, string>;
  sources: Record<MusicSourceId, MusicSourceConfig>;
  kuwo: { legacySearch: boolean; musicServiceSearch: boolean; playbackRoute: "legacy" | "prefer-music-service" | "music-service" };
};
export type MusicSourcesResponse = {
  config: MusicSourcesConfig;
  revision: string;
  supported: Record<MusicSourceId, MusicCapability[]>;
};
