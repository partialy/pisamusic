import { LINK_SOURCES, type LinkSource } from "../services/musicLinks/types";

export function musicLinkProxyRollout(): { android: readonly LinkSource[]; desktop: readonly LinkSource[] } {
  const platforms = new Set((process.env.MUSIC_LINK_PROXY_PLATFORMS ?? "").split(",").map(value => value.trim()));
  return {
    android: platforms.has("android") ? LINK_SOURCES : [],
    desktop: platforms.has("desktop") ? LINK_SOURCES : [],
  };
}

export function musicLinkDownloadRollout() {
  const platforms = new Set((process.env.MUSIC_LINK_DOWNLOAD_PLATFORMS ?? "").split(",").map(value => value.trim()));
  const playback = musicLinkProxyRollout();
  return {
    android: platforms.has("android") ? playback.android.filter(source => source !== "apple") : [],
    desktop: platforms.has("desktop") ? playback.desktop.filter(source => source !== "apple") : [],
  };
}
