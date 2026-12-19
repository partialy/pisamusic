import { createReadStream, createWriteStream } from "node:fs";
import { rm, stat } from "node:fs/promises";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { net, BrowserWindow } from "electron";
import { diagnosticFetch } from "../clientLogs/diagnosticFetch";
import { diagnosticErrorDetails } from "../clientLogs/searchDetails";
import { getGuestPlaybackQuota } from "../music/guestPlaybackQuota";
import { refreshUserPermissions, getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { isPlaybackTrackAllowed, normalizePlayableTrackForCurrentAccount } from "../music/qualityAccess";
import { identityRevision, onAccountIdentityChanged } from "../account/accountIdentity";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { getAppDataPath, getDatabasePath } from "../core/appPaths";
import { getAppDatabase } from "../database";
import { isListenTogetherSocketConnected } from "../listenTogether/listenTogetherSocketClient";
import { resolvePlayableUrl } from "../music/musicService";
import {CustomPlaybackSession} from "../customSource/customPlaybackSession";
import {customMode,resolveLocalResource,canFallbackFromServer} from "../customSource/businessRouting";
import {executeProviderOrder} from "../customSource/routeExecution";
import { isExplicitNoSourceError, NoAvailableSourceError } from "../music/sourceFallback/types";
import {
  getPlaybackSourceResolver,
  registerPlaybackSourcePhysicalCacheLookup,
} from "../music/sourceFallback/singleton";
import type { PlayableMusicSource } from "../music/types";
import { isAllSongSource, musicServiceMediaHeaders } from "../../src/musicQuality/musicSourceRuntime";
import { logger } from "../utils/logger";
import { createMediaCacheKey, getMediaCacheIdentity } from "./cacheKey";
import { MediaCacheRepository } from "./cacheRepository";
import {
  createSegmentTempPath,
  finalizeSegmentFile,
  isManagedCacheFile,
  removeManagedFiles,
  resolveManagedCacheRoot,
} from "./cacheStorage";
import { formatByteRange, parseByteRange } from "./range";
import { FullCacheCoordinator, canFillCache, missingRanges } from "./fullCacheCoordinator";
import { recoveringStream } from "./recoveringStream";
import {cachePrefix} from "./cachePrefix";
import {setTimeout as delay} from "node:timers/promises";
import {beginDiagnostic,captureDiagnosticContext,withCapturedDiagnosticContext,recordDiagnostic} from "../clientLogs/capture";
import { assertSegmentIntegrity, cacheableRemoteRange, validRemoteBodyLength, type CacheableRemoteRange } from "./integrity";
import type {
  ByteRange,
  MediaCacheDescriptor,
  MediaCachePolicy,
  MediaCacheSegment,
  MediaCacheStatus,
  MediaCacheTrack,
} from "./types";

type LocalCacheSetting = {
  cacheDirectory?: string;
  cacheLimitGb?: number;
};

const BYTES_PER_GB = 1024 ** 3;
const ORIGIN_URL_TTL_MS = 5 * 60_000;
const MAX_DESCRIPTORS = 500;
const FOREGROUND_PREFIX_BYTES=256*1024;
const BACKGROUND_SEGMENT_BYTES=4*1024*1024;

function normalizeQualityKeyForCompare(key: string): string {
  if (!key.startsWith("wy-br:")) return key;
  const br = Number(key.slice("wy-br:".length));
  if (!Number.isFinite(br)) return key;
  if (br <= 128_000) return "wy-level:standard";
  if (br <= 192_000) return "wy-level:higher";
  if (br <= 320_000) return "wy-level:exhigh";
  return "wy-level:lossless";
}

class PlaybackQualityChanged extends Error {
  readonly qualityKey: string;
  readonly url: string;
  constructor(qualityKey: string, url: string) {
    super("播放音质已调整"); this.qualityKey = qualityKey; this.url = url;
  }
}

export class MediaCacheManager {
  private readonly repository: MediaCacheRepository;
  private readonly descriptors = new Map<string, MediaCacheDescriptor>();
  private readonly inflightWrites = new Map<string, Promise<void>>();
  private readonly fullCache = new FullCacheCoordinator();
  private readonly customPlayback = new CustomPlaybackSession();
  private playbackIdentity = -1;
  private playbackGeneration=0;
  private playbackController=new AbortController();
  private activeDescriptor:MediaCacheDescriptor|undefined;
  private readonly unsubscribeIdentity=onAccountIdentityChanged(()=>this.cancelBackground());
  private policy: MediaCachePolicy | null = null;
  private cacheEpoch = 0;
  private cacheWriteController=new AbortController();
  private closed = false;

  constructor() {
    this.repository = new MediaCacheRepository(getDatabasePath("media-cache-index.db"));
    registerPlaybackSourcePhysicalCacheLookup(async (song, qualityKey) => {
      const candidateTrack: MediaCacheTrack = {
        source: song.source as PlayableMusicSource,
        id: song.id,
        urlParam: song.urlParam || song.id,
        qualityKey,
        musicServiceExtra: song.musicServiceExtra,
      };
      const ready = await this.isPhysicalCacheReady(candidateTrack);
      if (!ready) return null;
      return {
        actualSong: song,
        actualQualityKey: qualityKey,
        actualRouteIdentity: "",
        cacheKey: createMediaCacheKey(candidateTrack),
      };
    });
  }

  recordPlaybackState(playing:boolean){const descriptor=this.activeDescriptor;if(!descriptor)return false;withCapturedDiagnosticContext(descriptor.diagnostic,()=>recordDiagnostic("playback_state",playing?"playing":"stopped",{source:descriptor.track.source}));return true;}
  cancelBackground(){this.customPlayback.clear();this.playbackGeneration++;this.activeDescriptor=undefined;this.playbackController.abort();this.playbackController=new AbortController();this.fullCache.activate("");}
  private checkGeneration(generation:number){if(this.closed||generation!==this.playbackGeneration)throw new Error("播放会话已切换");}
  private signalFor(descriptor:MediaCacheDescriptor){if(this.activeDescriptor!==descriptor)throw new Error("播放会话已切换");return this.playbackController.signal;}

  async initialize() {
    await this.refreshPolicy();
  }

  async preparePlaybackUrl(track: MediaCacheTrack) {
    if (!isCacheableSource(track.source)) {this.fullCache.activate("");return { url: await resolvePlayableUrl(track) };}
    this.cancelBackground();
    const generation=this.playbackGeneration;
    const signal=this.playbackController.signal;
    const revision = identityRevision();
    const policy = await this.getPolicy();
    const fallbackResolver = getPlaybackSourceResolver();
    // Original complete physical cache always precedes any source matching or link request.
    let original:MediaCacheTrack|undefined;
    try {original=normalizePlayableTrackForCurrentAccount(track);}catch{/* source policy may permit fallback */}
    const originalKey=original?.qualityKey?createMediaCacheKey(original):undefined;
    if(policy.enabled && original && originalKey && !track.excludedCandidates?.includes(original.source+"_"+getMediaCacheIdentity(original).songId) && await this.isPhysicalCacheReady(original)){
      this.checkGeneration(generation);
      const descriptor:MediaCacheDescriptor={revision,cacheKey:originalKey,track:original,originUrl:"",originResolvedAt:0};
      this.requireAllowed(descriptor);
      this.repository.saveSongInfo(originalKey,original);
      this.registerDescriptor(descriptor);
      recordDiagnostic("media_cache_hit","ok",{source:original.source,cacheKey:originalKey,qualityKey:original.qualityKey});
      return {url:`pisacache://media/${originalKey}`,qualityKey:original.qualityKey,fromCache:true};
    }
    if(policy.enabled && original && originalKey){
      const alias=this.repository.getAlias(originalKey);
      if(alias?.source===original.source && alias.songId===getMediaCacheIdentity(original).songId && !track.excludedCandidates?.includes(alias.source+"_"+alias.songId)){
        const actual={...original,qualityKey:alias.qualityKey,quality:undefined,br:undefined,level:undefined};
        if(createMediaCacheKey(actual)===alias.cacheKey&&await this.isPhysicalCacheReady(actual)){
          this.checkGeneration(generation);
          const descriptor:MediaCacheDescriptor={revision,cacheKey:alias.cacheKey,track:actual,originUrl:"",originResolvedAt:0};
          this.requireAllowed(descriptor);this.repository.saveSongInfo(alias.cacheKey,actual);this.registerDescriptor(descriptor);
          recordDiagnostic("media_cache_hit","ok",{source:actual.source,cacheKey:alias.cacheKey,qualityKey:actual.qualityKey});
          return {url:`pisacache://media/${alias.cacheKey}`,qualityKey:alias.qualityKey,fromCache:true};
        }
      }
    }
    if(policy.enabled)recordDiagnostic("media_cache_miss","ok",{source:track.source,cacheKey:originalKey,qualityKey:original?.qualityKey});

    const builtin=async()=>{
    if (track.source !== "kg-lite" && !track.forceOriginalSource && fallbackResolver.isFallbackEnabledFor(track.source)) {
      const originId = String(track.urlParam || track.id || "").trim();
      if (!originId) throw new Error("歌曲 ID 不能为空");
      let originalQualityKey = track.qualityKey;
      try {
        originalQualityKey = normalizePlayableTrackForCurrentAccount(track).qualityKey;
      } catch {
        // 原源能力可能已在后台禁用，允许交由换源调度器跳过原源尝试替代源
      }
      const durationSec =
        typeof track.durationMs === "number" && track.durationMs > 0
          ? Math.round(track.durationMs / 1000)
          : typeof track.duration === "number" && track.duration > 0
            ? track.duration > 10_000
              ? Math.round(track.duration / 1000)
              : Math.round(track.duration)
            : null;
      const durationMsVal =
        typeof track.durationMs === "number" && track.durationMs > 0
          ? Math.round(track.durationMs)
          : typeof track.duration === "number" && track.duration > 10_000
            ? Math.round(track.duration)
            : typeof track.duration === "number" && track.duration > 0
              ? Math.round(track.duration * 1000)
              : null;
      const alias=policy.enabled&&originalKey&&!track.listenTogetherActive&&!isListenTogetherSocketConnected()?this.repository.getAlias(originalKey):null;
      if(alias&&fallbackResolver.isCachedFallbackTargetAllowed(track.source,alias.source)&&!track.excludedCandidates?.includes(alias.source+"_"+alias.songId)){
        const actual={...track,source:alias.source as PlayableMusicSource,id:alias.songId,urlParam:alias.songId,qualityKey:alias.qualityKey,musicServiceExtra:undefined};
        if(createMediaCacheKey(actual)===alias.cacheKey&&await this.isPhysicalCacheReady(actual)){
          this.checkGeneration(generation);
          const descriptor:MediaCacheDescriptor={revision,cacheKey:alias.cacheKey,track:actual,originUrl:"",originResolvedAt:0};
          this.requireAllowed(descriptor);this.registerDescriptor(descriptor);
          recordDiagnostic("media_cache_hit","ok",{source:actual.source,switched:true,cacheKey:alias.cacheKey,qualityKey:actual.qualityKey});
          return {url:`pisacache://media/${alias.cacheKey}`,qualityKey:alias.qualityKey,actualSource:alias.source,actualSongId:alias.songId,isSwitched:true,fromCache:true};
        }
      }
      const resolved = await fallbackResolver.resolve({
        song: {
          id: originId,
          urlParam: track.urlParam || originId,
          source: track.source,
          name: String(track.name || ""),
          artist: String(track.singer || ""),
          album: track.album,
          durationSec,
          durationMs: durationMsVal,
          kgMixSongId: track.kgMixSongId,
          musicServiceExtra: track.musicServiceExtra,
          availableForPlayback: true,
        },
        originalQualityKey,
        identityRevision: revision,
        listenTogetherActive: Boolean(track.listenTogetherActive) || isListenTogetherSocketConnected(),
        excludedCandidates: new Set(track.excludedCandidates ?? []),
        allowNetwork: true,
        triggerReason: track.triggerReason ?? "initial",
      });
      if (revision !== identityRevision()) throw new Error("账号状态已变化");
      const actualTrack = normalizePlayableTrackForCurrentAccount({
        source: resolved.actualSong.source as PlayableMusicSource,
        id: resolved.actualSong.id,
        urlParam: resolved.actualSong.urlParam || resolved.actualSong.id,
        qualityKey: resolved.actualQualityKey,
        musicServiceExtra: resolved.actualSong.musicServiceExtra,
        name: resolved.actualSong.name,
        singer: resolved.actualSong.artist,
        album: resolved.actualSong.album,
      });
      if (!isPlaybackTrackAllowed(actualTrack)) throw new Error("播放音质策略已变化");
      const actualCacheKey = createMediaCacheKey(actualTrack);
      const descriptor: MediaCacheDescriptor = {
        revision,
        cacheKey: actualCacheKey,
        track: { ...actualTrack },
        originUrl: resolved.url,
        originResolvedAt: resolved.url ? Date.now() : 0,
      };
      this.checkGeneration(generation);this.requireAllowed(descriptor);
      if (policy.enabled) {
        this.repository.upsertEntry({ cacheKey: actualCacheKey, ...getMediaCacheIdentity(actualTrack) });
        this.repository.saveSongInfo(actualCacheKey,actualTrack);
        if(originalKey&&originalKey!==actualCacheKey)this.repository.saveAlias(originalKey,actualCacheKey);
      }
      this.checkGeneration(generation);
      this.registerDescriptor(descriptor);
      if(resolved.fromPhysicalCache)recordDiagnostic("media_cache_hit","ok",{source:actualTrack.source,switched:resolved.isSwitched,cacheKey:actualCacheKey,qualityKey:actualTrack.qualityKey});
      return {
        url: `pisacache://media/${actualCacheKey}`,
        qualityKey: actualTrack.qualityKey,
        actualSource: resolved.actualSong.source,
        actualSongId: resolved.actualSong.id,
        isSwitched: resolved.isSwitched,
        fromCache: resolved.fromPhysicalCache,
      };
    }

    track = normalizePlayableTrackForCurrentAccount(track);
    let cacheKey = createMediaCacheKey(track);
    let originUrl = "";
    // Auto keys are never persisted: the returned quality identifies the actual request.
    {
      let effectiveKey = "";
      const unavailable = () => new NoAvailableSourceError("该歌曲无可用源", [{source:track.source,candidateId:track.urlParam || track.id,stage:"resolve_url",outcome:"invalid_url",durationMs:0}]);
      try { originUrl = await resolvePlayableUrl(track, key => { effectiveKey = key; }); }
      catch (error) { if (isExplicitNoSourceError(error)) throw unavailable(); throw error; }
      if (!originUrl && effectiveKey) throw unavailable();
      if (!originUrl || !effectiveKey) throw new Error("播放地址或实际音质为空");
      if (revision !== identityRevision()) throw new Error("账号状态已变化");
      const requestedKey = track.qualityKey;
      if (requestedKey && normalizeQualityKeyForCompare(effectiveKey) !== normalizeQualityKeyForCompare(requestedKey)) {
        const effectiveTrackAllowed = track.source === "kg-lite" && isPlaybackTrackAllowed({ ...track, qualityKey: effectiveKey });
        const expectedByPolicy = normalizePlayableTrackForCurrentAccount(track).qualityKey;
        if (!effectiveTrackAllowed && (!expectedByPolicy || normalizeQualityKeyForCompare(expectedByPolicy) !== normalizeQualityKeyForCompare(effectiveKey))) {
          await refreshUserPermissions();
        }
      }
      if (effectiveKey !== requestedKey) {
        track = { ...track, qualityKey: effectiveKey, quality: undefined, br: undefined, level: undefined };
      }
      cacheKey = createMediaCacheKey(track);
    }
    if (revision !== identityRevision() || !isPlaybackTrackAllowed(track)) throw new Error("播放音质策略已变化");
    const descriptor: MediaCacheDescriptor = { revision, cacheKey, track: { ...track }, originUrl, originResolvedAt: originUrl ? Date.now() : 0 };
    this.checkGeneration(generation);this.requireAllowed(descriptor);
    if (policy.enabled) {
      this.repository.upsertEntry({ cacheKey, ...getMediaCacheIdentity(track) });
      this.repository.saveSongInfo(cacheKey,track);
      if(originalKey&&originalKey!==cacheKey)this.repository.saveAlias(originalKey,cacheKey);
    }
    this.checkGeneration(generation);
    this.registerDescriptor(descriptor);
    return { url: `pisacache://media/${cacheKey}`, qualityKey: track.qualityKey };
    };
    this.checkGeneration(generation);
    const mode=original&&!track.excludedCandidates?.includes(original.source+"_"+getMediaCacheIdentity(original).songId)?customMode(original,"play"):"builtin";
    const result=await executeProviderOrder(mode,async()=>original?resolveLocalResource(original,"play",signal):undefined,builtin,canFallbackFromServer,signal);
    this.checkGeneration(generation);
    if(result.kind==="builtin")return result.value;
    return {url:this.customPlayback.register(result.value,signal),qualityKey:original?.qualityKey};
  }

  private registerDescriptor(descriptor: MediaCacheDescriptor) {
    descriptor.diagnostic??=captureDiagnosticContext();
    this.activeDescriptor=descriptor;this.playbackIdentity=descriptor.revision;this.fullCache.activate(descriptor.cacheKey);
    this.descriptors.delete(descriptor.cacheKey);
    this.descriptors.set(descriptor.cacheKey, descriptor);
    this.trimDescriptors();
  }

  private requireAllowed(descriptor: MediaCacheDescriptor) {
    if(descriptor.revision!==identityRevision())throw new Error("账号状态已变化");
    if (!isPlaybackTrackAllowed(descriptor.track) ||
        createMediaCacheKey(descriptor.track) !== descriptor.cacheKey ||
        !canMusicSource(descriptor.track.source, "play", getCachedBootstrapSync(), Boolean(getStartupServiceState().localMode))) {
      throw new Error("播放音质策略已变化");
    }
  }

  handleRequest(request: Request): Promise<Response> {
    if(new URL(request.url).host==="custom")return this.customPlayback.handle(request);
    const descriptor=this.descriptors.get(parseCacheKey(request.url));
    return withCapturedDiagnosticContext(descriptor?.diagnostic,async()=>{
      const finish=beginDiagnostic("media_cache_request",{source:descriptor?.track.source});
      try{const response=await this.handleRequestInternal(request);finish(response.ok?"ok":response.status===410?"cancelled":"failed",{status:response.status});return response;}
      catch(error){finish("failed",diagnosticErrorDetails(error));throw error;}
    });
  }
  private async handleRequestInternal(request: Request): Promise<Response> {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return new Response("Method Not Allowed", { status: 405 });
    }
    const cacheKey = parseCacheKey(request.url);
    if (!cacheKey) return new Response("Not Found", { status: 404 });

    const descriptor = this.descriptors.get(cacheKey);
    if (!descriptor||descriptor!==this.activeDescriptor) return new Response("Cache descriptor expired", { status: 410 });
    try {
      const playbackSignal=this.signalFor(descriptor);
      this.requireAllowed(descriptor);
      const policy = await this.getPolicy();
      playbackSignal.throwIfAborted();
      const entry = policy.enabled ? this.repository.getEntry(cacheKey) : null;
      const rangeHeader = request.headers.get("range");
      const range = parseByteRange(rangeHeader, entry?.totalBytes ?? 0);
      if (rangeHeader && !range) {
        return new Response(null, {
          status: 416,
          headers: entry?.totalBytes
            ? { "content-range": `bytes */${entry.totalBytes}` }
            : undefined,
        });
      }

      const localResponse = policy.enabled ? await this.tryServeLocal(cacheKey, range, request.method === "HEAD", descriptor) : null;
      if (localResponse) {
        if (request.method === "GET") {
          recordDiagnostic("media_cache_range_hit","ok",{source:descriptor.track.source,cacheKey,qualityKey:descriptor.track.qualityKey});
          this.scheduleFullCache(descriptor);
        }
        return localResponse;
      }
      if (request.method === "GET") this.fullCache.cancel(); // prioritize foreground seek/miss
      return await this.fetchAndCache(request, descriptor, range);
    } catch (error) {
      if (error instanceof PlaybackQualityChanged) {
        if (descriptor&&descriptor===this.activeDescriptor) {
          const track = { ...descriptor.track, qualityKey: error.qualityKey, quality: undefined, br: undefined, level: undefined };
          const nextKey = createMediaCacheKey(track);
          const next = { diagnostic:descriptor.diagnostic, revision: identityRevision(), cacheKey: nextKey, track, originUrl: error.url, originResolvedAt: Date.now() };
          if (isPlaybackTrackAllowed(track)) {
            this.cancelBackground();this.registerDescriptor(next);
            for (const win of BrowserWindow.getAllWindows()) if (!win.isDestroyed()) win.webContents.send("music:playback-quality-changed", { cacheKey, url: `pisacache://media/${nextKey}`, qualityKey: error.qualityKey });
          }
        }
        return new Response("Playback quality changed", { status: 409 });
      }
      if(descriptor!==this.activeDescriptor)return new Response("Playback session changed",{status:410});
      const quota = getGuestPlaybackQuota(error);
      if (quota) {
        for (const win of BrowserWindow.getAllWindows()) {
          if (!win.isDestroyed()) win.webContents.send("music:playback-quota", { ...quota, cacheKey });
        }
        return new Response(quota.message, { status: 403 });
      }
      logger.warn("媒体缓存协议处理失败", {
        message: error instanceof Error ? error.message : String(error),
      });
      return new Response("Media cache unavailable", { status: 502 });
    }
  }

  async getStatus(): Promise<MediaCacheStatus> {
    const policy = await this.getPolicy();
    const stats = this.repository.getStats();
    return {
      enabled: policy.enabled,
      directory: policy.directory,
      limitBytes: policy.limitBytes,
      usedBytes: stats.usedBytes,
      entryCount: stats.entryCount,
      readyCount: stats.readyCount,
      writingCount: this.inflightWrites.size + this.fullCache.size,
      fallbackDirectory: policy.fallbackDirectory,
    };
  }

  async refreshPolicy() {
    this.fullCache.cancel();this.cacheWriteController.abort();this.cacheWriteController=new AbortController();
    this.cacheEpoch += 1;
    const setting = getAppDatabase().getSetting<LocalCacheSetting>("local-setting")?.value;
    const configuredDirectory = typeof setting?.cacheDirectory === "string"
      ? setting.cacheDirectory.trim()
      : "";
    const limitGb = normalizeLimitGb(setting?.cacheLimitGb);
    const location = await resolveManagedCacheRoot(
      configuredDirectory,
      getAppDataPath("media-cache"),
    );
    this.policy = {
      enabled: limitGb > 0,
      configuredDirectory,
      directory: location.directory,
      limitBytes: Math.round(limitGb * BYTES_PER_GB),
      fallbackDirectory: location.fallbackDirectory,
    };
    await this.evictIfNeeded();
    return this.getStatus();
  }

  async clear() {
    this.fullCache.cancel();this.cacheWriteController.abort();this.cacheWriteController=new AbortController();
    this.cacheEpoch += 1;
    const filePaths = this.repository.clearAll();
    await removeManagedFiles(filePaths);
    return this.getStatus();
  }

  close() {
    if (this.closed) return;
    this.closed = true;
    this.unsubscribeIdentity();this.cancelBackground();this.cacheWriteController.abort();
    this.cacheEpoch += 1;
    registerPlaybackSourcePhysicalCacheLookup(null);
    this.repository.close();
  }

  private cacheMetadataBackfilled=false;
  listSongs(keyword:string,offset:number,limit:number){
    if(!this.cacheMetadataBackfilled){
      // Best-effort offline enrichment for old index entries. No metadata network requests.
      try{
        const history=getAppDatabase().listPlayHistory(500);
        const byId=new Map<string,{name:string;singer:string;album:string}>();
        for(const row of history){
          const info={name:row.title,singer:row.artist,album:row.album};
          for(const id of [row.trackId,row.payload.urlParam]){
            if(id==null)continue;const key=row.source+"|"+String(id);
            if(!byId.has(key))byId.set(key,info);
          }
        }
        for(const entry of this.repository.listEvictionCandidates()){
          const info=byId.get(entry.source+"|"+entry.songId);
          if(info)this.repository.saveSongInfo(entry.cacheKey,info);
        }
        this.cacheMetadataBackfilled=true;
      }catch{/* Metadata is optional, cache index remains available. */}
    }
    return this.repository.listSongs(keyword,offset,limit);
  }
  async isPhysicalCacheReady(track: MediaCacheTrack): Promise<boolean> {
    const policy = await this.getPolicy();
    if (!policy.enabled || !track.qualityKey || !isPlaybackTrackAllowed(track) || !canMusicSource(track.source,"play",getCachedBootstrapSync(),Boolean(getStartupServiceState().localMode))) return false;
    const cacheKey = createMediaCacheKey(track);
    const entry = this.repository.getEntry(cacheKey);
    if (!entry || entry.status !== "ready" || entry.totalBytes <= 0) return false;
    const segments = this.repository.findCoveringSegments(cacheKey, 0, entry.totalBytes - 1);
    if (!segments.length || segments.some((segment) => !isManagedCacheFile(segment.filePath))) {
      return false;
    }
    for(const segment of segments){
      try{await assertSegmentIntegrity(segment);}
      catch{await this.invalidateSegment(segment);return false;}
    }
    return true;
  }

  private async tryServeLocal(cacheKey: string, range: ByteRange | null, headOnly: boolean, descriptor?: MediaCacheDescriptor) {
    const entry = this.repository.getEntry(cacheKey);
    if (!entry || entry.totalBytes <= 0) return null;

    const requested = range ?? (entry.status === "ready"
      ? { start: 0, end: entry.totalBytes - 1 }
      : null);
    if (!requested || requested.end === null) return null;
    const segments = this.repository.findCoveringSegments(cacheKey, requested.start, requested.end);
    if (!segments.length || segments.some((segment) => !isManagedCacheFile(segment.filePath))) {
      return null;
    }

    try {
      for(const segment of segments){
        try{await assertSegmentIntegrity(segment);}
        catch{await this.invalidateSegment(segment);return null;}
      }
      if (descriptor) this.requireAllowed(descriptor);
      this.repository.touchHit(cacheKey);
      const headers = createMediaHeaders(
        entry.mimeType,
        requested.end - requested.start + 1,
        range ? { start: requested.start, end: requested.end, total: entry.totalBytes } : null,
      );
      return new Response(
        headOnly ? null : this.guardStream(
          descriptor ? this.recoverRange(descriptor,createLocalRangeStream(segments,requested.start,requested.end,segment=>this.invalidateSegment(segment)),
            {start:requested.start,end:requested.end,total:entry.totalBytes},true)
            :createLocalRangeStream(segments,requested.start,requested.end),
          descriptor),
        { status: range ? 206 : 200, headers },
      );
    } catch (error) {
      if(this.closed||descriptor&&descriptor!==this.activeDescriptor)throw error;
      if (descriptor) this.requireAllowed(descriptor); // A policy change is not a corrupt cache entry.
      const staleFiles = this.repository.deleteEntry(cacheKey);
      await removeManagedFiles(staleFiles);
      return null;
    }
  }

  private async invalidateSegment(segment:MediaCacheSegment) {
    if(!this.closed&&this.repository.invalidateSegment(segment))await removeManagedFiles([segment.filePath]);
  }

  private recoverRange(descriptor:MediaCacheDescriptor,body:ReadableStream<Uint8Array>,range:CacheableRemoteRange,healCache=false,transferSignal?:AbortSignal){
    const revision=identityRevision(),playbackSignal=this.signalFor(descriptor);
    return recoveringStream(body,range,(start,end,signal)=>withCapturedDiagnosticContext(descriptor.diagnostic,async()=>{
      const finish=beginDiagnostic("media_cache_recover",{source:descriptor.track.source});
      try{
      playbackSignal.throwIfAborted();signal=AbortSignal.any([signal,playbackSignal,...(transferSignal?[transferSignal]:[])]);signal.throwIfAborted();
      if(this.closed||revision!==identityRevision())throw new Error("播放会话已变化");
      this.requireAllowed(descriptor);
      const requested={start,end};
      let response=await this.fetchOrigin(descriptor,requested,"GET",signal);
      if(response.status===401||response.status===403){await response.body?.cancel();descriptor.originUrl="";response=await this.fetchOrigin(descriptor,requested,"GET",signal);}
      const remote=cacheableRemoteRange(response,requested);
      if(!remote||remote.start!==start||remote.end!==end||remote.total!==range.total||!response.body){
        await response.body?.cancel();throw new Error("音频续拉区间校验失败");
      }
      if(healCache)this.scheduleFullCache(descriptor);
      finish("ok");return this.guardStream(response.body,descriptor);
      }catch(error){finish(signal.aborted||playbackSignal.aborted?"cancelled":"failed",diagnosticErrorDetails(error));throw error;}
    }),2,AbortSignal.any([playbackSignal,...(transferSignal?[transferSignal]:[])]));
  }

  private guardStream(body: ReadableStream<Uint8Array>, descriptor?: MediaCacheDescriptor) {
    if (!descriptor) return body;
    const signal=this.signalFor(descriptor);
    let checkedAt = 0;
    return body.pipeThrough(new TransformStream<Uint8Array, Uint8Array>({ transform: (chunk, controller) => {
      signal.throwIfAborted();
      if (Date.now() - checkedAt >= 1000) { this.requireAllowed(descriptor); checkedAt = Date.now(); }
      controller.enqueue(chunk);
    }}));
  }

  private async fetchAndCache(
    request: Request,
    descriptor: MediaCacheDescriptor,
    requestedRange: ByteRange | null,
  ) {
    const signal=AbortSignal.any([this.signalFor(descriptor),request.signal]);
    const signature = `${descriptor.cacheKey}:${request.headers.get("range") || "full"}`;
    const activeWrite = this.inflightWrites.get(signature);
    if (activeWrite) {
      await activeWrite.catch(() => undefined);
      signal.throwIfAborted();
      const cached = await this.tryServeLocal(
        descriptor.cacheKey,
        requestedRange,
        request.method === "HEAD",
        descriptor,
      );
      if (cached) return cached;
    }

    let response = await this.fetchOrigin(descriptor, requestedRange, request.method,signal);
    if (response.status === 401 || response.status === 403) {
      await response.body?.cancel();descriptor.originUrl = "";
      response = await this.fetchOrigin(descriptor, requestedRange, request.method,signal);
    }
    if (request.method === "HEAD" || !response.ok || !response.body) return response;

    const policy = await this.getPolicy();
    signal.throwIfAborted();this.requireAllowed(descriptor);
    const remoteRange = cacheableRemoteRange(response,requestedRange);
    const guarded = this.guardStream(remoteRange?this.recoverRange(descriptor,response.body,remoteRange,false,signal):response.body, descriptor);
    if (!policy.enabled || !remoteRange || remoteRange.total > policy.limitBytes) return new Response(guarded, { status: response.status, statusText: response.statusText, headers: response.headers });
    const known = this.repository.getEntry(descriptor.cacheKey);
    if(known?.totalBytes&&known.totalBytes!==remoteRange.total){this.cacheEpoch++;await removeManagedFiles(this.repository.deleteEntry(descriptor.cacheKey));signal.throwIfAborted();}
    this.repository.upsertEntry({cacheKey:descriptor.cacheKey,...getMediaCacheIdentity(descriptor.track),totalBytes:remoteRange.total,mimeType:response.headers.get("content-type")||undefined});
    const [playerBody, cacheBody] = guarded.tee();
    const prefixRange={...remoteRange,end:Math.min(remoteRange.end,remoteRange.start+FOREGROUND_PREFIX_BYTES-1)};
    const epoch = this.cacheEpoch;
    const cacheSignal=AbortSignal.any([signal,this.cacheWriteController.signal]);
    const persistTask = this.persistRemoteBody(
      descriptor,
      cachePrefix(cacheBody,prefixRange.end-prefixRange.start+1),
      prefixRange,
      response.headers.get("content-type") || "application/octet-stream",
      policy.directory,
      epoch,cacheSignal,true,
    ).catch((error) => {
      if(cacheSignal.aborted)return;
      logger.warn("媒体缓存分片写入失败", {
        cacheKey: descriptor.cacheKey,
        message: error instanceof Error ? error.message : String(error),
      });
    }).finally(() => {
      if (this.inflightWrites.get(signature) === persistTask) {
        this.inflightWrites.delete(signature);
      }
      if(epoch===this.cacheEpoch&&this.activeDescriptor===descriptor)this.scheduleFullCache(descriptor);
    });
    this.inflightWrites.set(signature, persistTask);

    return new Response(playerBody, {
      status: response.status,
      statusText: response.statusText,
      headers: response.headers,
    });
  }

  private async fetchOrigin(
    descriptor: MediaCacheDescriptor,
    requestedRange: ByteRange | null,
    method: string,
    signal?: AbortSignal,
  ) {
    const originUrl = await this.getOriginUrl(descriptor);
    signal?.throwIfAborted();
    const headers = new Headers(musicServiceMediaHeaders(descriptor.track.source, originUrl));
    if (requestedRange) headers.set("range", formatByteRange(requestedRange));
    return diagnosticFetch(originUrl, {
      method,
      headers,
      redirect: "follow",
      signal,
    }, (url,options)=>net.fetch(url,options), true);
  }

  private async getOriginUrl(descriptor: MediaCacheDescriptor) {
    this.requireAllowed(descriptor);
    if (descriptor.originUrl && Date.now() - descriptor.originResolvedAt < ORIGIN_URL_TTL_MS) {
      return descriptor.originUrl;
    }
    const revision = identityRevision();
    let effectiveKey = "";
    const originUrl = await resolvePlayableUrl(descriptor.track, key => { effectiveKey = key; });
    if (!originUrl || !effectiveKey) throw new Error("播放地址或实际音质为空");
    if (revision !== identityRevision()) throw new Error("账号状态已变化");
    const requestedKey = descriptor.track.qualityKey;
    if (requestedKey && normalizeQualityKeyForCompare(effectiveKey) !== normalizeQualityKeyForCompare(requestedKey)) {
      await refreshUserPermissions();
      if (revision !== identityRevision()) throw new Error("账号状态已变化");
      throw new PlaybackQualityChanged(effectiveKey, originUrl);
    }
    this.requireAllowed(descriptor);
    const parsed = new URL(originUrl);
    if (parsed.protocol !== "https:" && parsed.protocol !== "http:") {
      throw new Error("播放地址协议不受支持");
    }
    descriptor.originUrl = originUrl;
    descriptor.originResolvedAt = Date.now();
    return originUrl;
  }

  private async persistRemoteBody(
    descriptor: MediaCacheDescriptor,
    body: ReadableStream<Uint8Array>,
    remoteRange: CacheableRemoteRange,
    mimeType: string,
    root: string,
    epoch: number,
    signal?: AbortSignal,
    allowEviction=false,
  ) {
    const tempPath = await createSegmentTempPath(root, descriptor.cacheKey, remoteRange.start);
    let finalPath = "",committed=false;
    try {
      await pipeline(
        Readable.fromWeb(body as never),
        createWriteStream(tempPath, { flags: "wx" }),
        { signal },
      );
      signal?.throwIfAborted();
      const fileStat = await stat(tempPath);
      if (!validRemoteBodyLength(remoteRange,fileStat.size)) throw new Error("上游音频长度与响应声明不一致");
      if (epoch !== this.cacheEpoch || this.closed) return;
      signal?.throwIfAborted();
      this.requireAllowed(descriptor);

      const endByte = remoteRange.start + fileStat.size - 1;
      const totalBytes = remoteRange.total;
      const previous = this.repository.getEntry(descriptor.cacheKey);
      if (previous && previous.totalBytes > 0 && previous.totalBytes !== totalBytes) {
        // Refuse to mix segments from representations with different lengths.
        this.cacheEpoch++;
        await removeManagedFiles(this.repository.deleteEntry(descriptor.cacheKey));
        return;
      }
      finalPath = await finalizeSegmentFile(
        tempPath,
        root,
        descriptor.cacheKey,
        remoteRange.start,
        endByte,
      );
      if (epoch !== this.cacheEpoch || signal?.aborted || this.closed || this.activeDescriptor!==descriptor) {
        await rm(finalPath, { force: true });
        return;
      }
      this.requireAllowed(descriptor);
      const identity = getMediaCacheIdentity(descriptor.track);
      this.repository.upsertEntry({
        cacheKey: descriptor.cacheKey,
        ...identity,
        totalBytes,
        mimeType,
      });
      const covered=()=>this.repository.listSegments(descriptor.cacheKey).filter(s=>s.startByte>=remoteRange.start&&s.endByte<=endByte);
      const fits=()=>!!this.policy?.enabled&&this.repository.getStats().usedBytes-covered().reduce((n,s)=>n+s.sizeBytes,0)+fileStat.size<=this.policy.limitBytes;
      if(allowEviction&&!fits()){
        const excluded=[descriptor.cacheKey,...Array.from(this.inflightWrites.keys(),key=>key.split(":",1)[0])];
        for(const candidate of this.repository.listEvictionCandidates(excluded)){
          if(this.closed||epoch!==this.cacheEpoch||signal?.aborted||this.activeDescriptor!==descriptor)return;
          const paths=this.repository.deleteEntry(candidate.cacheKey);await removeManagedFiles(paths);
          if(this.closed||epoch!==this.cacheEpoch||signal?.aborted||this.activeDescriptor!==descriptor)return;
          if(fits())break;
        }
      }
      if(!fits())return;
      this.requireAllowed(descriptor);
      const replaced=covered().map(s=>s.filePath);
      this.repository.recordSegment({
        cacheKey: descriptor.cacheKey,
        startByte: remoteRange.start,
        endByte,
        filePath: finalPath,
        sizeBytes: fileStat.size,
        totalBytes,
        mimeType,
      });
      committed=true;
      await removeManagedFiles(replaced);
      await this.evictIfNeeded(descriptor.cacheKey);
    } finally {
      if(!committed&&finalPath)await rm(finalPath,{force:true}).catch(()=>undefined);
      await rm(tempPath, { force: true }).catch(() => undefined);
    }
  }

  private scheduleFullCache(descriptor:MediaCacheDescriptor) {
    if(this.closed||this.activeDescriptor!==descriptor||!isCacheableSource(descriptor.track.source)||!this.fullCache.isActive(descriptor.cacheKey)||this.playbackIdentity!==identityRevision())return;
    if([...this.inflightWrites.keys()].some(key=>key.startsWith(descriptor.cacheKey+":")))return;
    const epoch=this.cacheEpoch, revision=identityRevision();
    this.fullCache.start(descriptor.cacheKey,signal=>withCapturedDiagnosticContext(descriptor.diagnostic,async()=>{
      const finish=beginDiagnostic("media_cache_fill",{source:descriptor.track.source});
      const check=()=>{
        signal.throwIfAborted();
        if(this.closed||this.activeDescriptor!==descriptor||epoch!==this.cacheEpoch||revision!==identityRevision()||!this.fullCache.isActive(descriptor.cacheKey))throw new Error("缓存会话已变化");
        this.requireAllowed(descriptor);
      };
      const watchdog=setInterval(()=>{try{check();}catch{this.fullCache.cancel();}},1000);
      try{
        check();
        const policy=await this.getPolicy();
        check();
        const entry=this.repository.getEntry(descriptor.cacheKey);
        if(!policy.enabled||!entry?.totalBytes)return;
        for(const segment of this.repository.listSegments(descriptor.cacheKey)){check();try{await assertSegmentIntegrity(segment);}catch{await this.invalidateSegment(segment);}}
        const gaps=missingRanges(entry.totalBytes,this.repository.listSegments(descriptor.cacheKey));
        if(!gaps.length){finish("ok");return;}
        if(!canFillCache(policy.limitBytes,this.repository.getStats().usedBytes,gaps)){finish("unavailable");return;}
        const chunks=gaps.flatMap(gap=>{const result=[];for(let start=gap.start;start<=gap.end;start+=BACKGROUND_SEGMENT_BYTES)result.push({start,end:Math.min(gap.end,start+BACKGROUND_SEGMENT_BYTES-1)});return result;});
        for(const gap of chunks){
          check();
          if(!canFillCache(policy.limitBytes,this.repository.getStats().usedBytes,[gap]))return;
          let response:Response|undefined;
          for(let attempt=0;attempt<3;attempt++){
            check();try{response=await this.fetchOrigin(descriptor,gap,"GET",signal);if(response.status<500&&response.status!==429)break;await response.body?.cancel();response=undefined;}catch(error){if(!(error instanceof TypeError)||attempt===2)throw error;}
            if(attempt<2)await delay([500,1500][attempt],undefined,{signal});
          }
          if(!response)return;
          if(response.status===401||response.status===403){await response.body?.cancel();descriptor.originUrl="";response=await this.fetchOrigin(descriptor,gap,"GET",signal);}
          const remote=cacheableRemoteRange(response,gap);
          const whole=Boolean(remote&&response.status===200&&remote.start===0&&remote.end===entry.totalBytes-1);
          if(!response.body||!remote||remote.total!==entry.totalBytes||(!whole&&(remote.start!==gap.start||remote.end!==gap.end))){
            await response.body?.cancel();return;
          }
          check();
          await this.persistRemoteBody(descriptor,this.guardStream(this.recoverRange(descriptor,response.body,remote,false,signal),descriptor),remote,response.headers.get("content-type")||entry.mimeType,policy.directory,epoch,signal);
          if(whole)break;
        }
        finish(this.repository.getEntry(descriptor.cacheKey)?.status==="ready"?"ok":"unavailable");
      }catch(error){finish(signal.aborted?"cancelled":"failed",diagnosticErrorDetails(error));throw error;}finally{clearInterval(watchdog);}
    }));
  }

  private async evictIfNeeded(currentCacheKey?: string) {
    const policy = this.policy;
    if (!policy) return;
    let usedBytes = this.repository.getStats().usedBytes;
    if (policy.enabled && usedBytes <= policy.limitBytes) return;

    const targetBytes = policy.enabled ? Math.floor(policy.limitBytes * 0.9) : 0;
    const excluded = policy.enabled?Array.from(this.inflightWrites.keys(), (key) => key.split(":", 1)[0]):[];
    if(policy.enabled&&currentCacheKey)excluded.push(currentCacheKey);
    for (const entry of this.repository.listEvictionCandidates(excluded)) {
      const paths = this.repository.deleteEntry(entry.cacheKey);
      await removeManagedFiles(paths);
      usedBytes = Math.max(0, usedBytes - entry.cachedBytes);
      if (usedBytes <= targetBytes) break;
    }
  }

  private async getPolicy() {
    if (!this.policy) await this.refreshPolicy();
    return this.policy as MediaCachePolicy;
  }

  private trimDescriptors() {
    while (this.descriptors.size > MAX_DESCRIPTORS) {
      const oldestKey = this.descriptors.keys().next().value as string | undefined;
      if (!oldestKey) break;
      this.descriptors.delete(oldestKey);
    }
  }
}

function isCacheableSource(source: string) {
  return isAllSongSource(source) && source !== "local" && source !== "cloud";
}

function normalizeLimitGb(value: unknown) {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) return 10;
  return Math.max(0, Math.min(1024, Math.round(parsed * 10) / 10));
}

function parseCacheKey(value: string) {
  try {
    const url = new URL(value);
    if (url.protocol !== "pisacache:" || url.hostname !== "media") return "";
    const cacheKey = url.pathname.replace(/^\/+/, "");
    return /^[a-f0-9]{64}$/.test(cacheKey) ? cacheKey : "";
  } catch {
    return "";
  }
}

function createMediaHeaders(
  mimeType: string,
  contentLength: number,
  range: { start: number; end: number; total: number } | null,
) {
  const headers = new Headers({
    "accept-ranges": "bytes",
    "cache-control": "no-store",
    "content-length": String(contentLength),
    "content-type": mimeType || "application/octet-stream",
  });
  if (range) headers.set("content-range", `bytes ${range.start}-${range.end}/${range.total}`);
  return headers;
}

function createLocalRangeStream(segments: MediaCacheSegment[], startByte: number, endByte: number,onBadSegment?:(segment:MediaCacheSegment)=>Promise<void>) {
  const stream = Readable.from(readSegmentRange(segments, startByte, endByte,onBadSegment));
  return Readable.toWeb(stream) as ReadableStream<Uint8Array>;
}

async function* readSegmentRange(
  segments: MediaCacheSegment[],
  startByte: number,
  endByte: number,
  onBadSegment?:(segment:MediaCacheSegment)=>Promise<void>,
) {
  let nextByte = startByte;
  for (const segment of segments) {
    const sliceStart = Math.max(nextByte, segment.startByte);
    const sliceEnd = Math.min(endByte, segment.endByte);
    if (sliceStart > sliceEnd) continue;
    const fileStart = sliceStart - segment.startByte;
    const fileEnd = sliceEnd - segment.startByte;
    let actual = 0;
    try {
      for await (const chunk of createReadStream(segment.filePath, { start: fileStart, end: fileEnd })) {
        actual += chunk.length;
        yield chunk;
      }
      if (actual !== fileEnd - fileStart + 1) throw new Error("缓存分片读取不完整");
    }catch(error){await onBadSegment?.(segment);throw error;}
    nextByte = sliceEnd + 1;
    if (nextByte > endByte) break;
  }
}
