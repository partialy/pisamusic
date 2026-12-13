import { protocol } from "electron";
import {isPersonalCloudSongId} from "../../src/types/personalCloud";
import {resolvePersonalCloudUrl} from "../personalCloud/service";
import { resolvePlayableUrl } from "../music/musicService";
import { logger } from "../utils/logger";
import type { MediaCacheTrack } from "./types";
import { MediaCacheManager } from "./mediaCacheManager";

const MEDIA_CACHE_SCHEME = "pisacache";
let manager: MediaCacheManager | null = null;
let protocolHandled = false;
let schemeRegistered = false;

export function registerMediaCacheScheme() {
  if (schemeRegistered) return;
  protocol.registerSchemesAsPrivileged([{
    scheme: MEDIA_CACHE_SCHEME,
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      stream: true,
      corsEnabled: true,
    },
  }]);
  schemeRegistered = true;
}

export async function setupMediaCacheProtocol() {
  try {
    if (!manager) {
      manager = new MediaCacheManager();
      await manager.initialize();
    }
    if (!protocolHandled) {
      protocol.handle(MEDIA_CACHE_SCHEME, (request) => requireManager().handleRequest(request));
      protocolHandled = true;
    }
  } catch (error) {
    manager?.close();
    manager = null;
    logger.warn("媒体缓存初始化失败，已回退为在线播放", {
      message: error instanceof Error ? error.message : String(error),
    });
  }
}

export async function prepareMediaPlaybackUrl(track: MediaCacheTrack) {
  if(isPersonalCloudSongId(track.id)||isPersonalCloudSongId(track.urlParam)){manager?.cancelBackground();if(track.listenTogetherActive)throw new Error('私人云盘不支持一起听');return {url:await resolvePersonalCloudUrl(track.source,String(track.id))};}
  // Do not retry a failed policy/quality check via an unguarded origin URL.
  if (track.source === "local" || track.source === "cloud") {manager?.cancelBackground();return { url: await resolvePlayableUrl(track) };}
  if (!manager) await setupMediaCacheProtocol();
  if (!manager) throw new Error("在线媒体播放服务暂不可用");
  return manager.preparePlaybackUrl(track);
}

export function recordMediaPlaybackState(playing:boolean){return manager?.recordPlaybackState(playing)??false;}

export async function listMediaCacheSongs(keyword:string,offset:number,limit:number) {
  if(!manager) await setupMediaCacheProtocol();
  return manager?.listSongs(typeof keyword==="string"?keyword:"",Number.isFinite(offset)?Math.max(0,Math.floor(offset)):0,Number.isFinite(limit)?Math.max(1,Math.min(100,Math.floor(limit))):20)??{total:0,list:[]};
}

export function getMediaCacheStatus() {
  return manager ? manager.getStatus() : Promise.resolve(emptyStatus());
}

export async function refreshMediaCachePolicy() {
  if (!manager) await setupMediaCacheProtocol();
  return manager ? manager.refreshPolicy() : emptyStatus();
}

export function clearMediaCache() {
  return manager ? manager.clear() : Promise.resolve(emptyStatus());
}

export function closeMediaCache() {
  manager?.close();
  manager = null;
}

function requireManager() {
  if (!manager) throw new Error("媒体缓存尚未初始化");
  return manager;
}

function emptyStatus() {
  return {
    enabled: false,
    directory: "",
    limitBytes: 0,
    usedBytes: 0,
    entryCount: 0,
    readyCount: 0,
    writingCount: 0,
    fallbackDirectory: true,
  };
}
