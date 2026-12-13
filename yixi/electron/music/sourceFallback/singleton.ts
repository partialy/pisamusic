import {
  getLowestPlaybackOption,
  isQualityKeyAllowed,
} from "../../../src/musicQuality/musicQualityPolicy";
import { canMusicSource } from "../../../src/musicQuality/musicSourceRuntime";
import { getCachedBootstrapSync, getStartupServiceState } from "../../system/systemClient";
import { resolveSingleSourcePlayableUrl } from "../musicService";
import { getCurrentQualityAccessLevel } from "../qualityAccess";
import {
  PlaybackSourceMatchCache,
  SqlitePlaybackSourceMatchCacheStore,
} from "./matchCache";
import { parsePlaybackSourcePolicySnapshot } from "./policy";
import {
  PlaybackSourceMetadataCache,
  SqlitePlaybackSourceMetadataStore,
} from "./metadataCache";
import { DefaultPlaybackSourceMetadataGateway } from "./metadataGateway";
import { PlaybackSourceMetadataResolver } from "./metadataResolver";
import { PlaybackSourceResolver } from "./resolver";
import { DefaultPlaybackSourceSearchGateway } from "./searchGateway";
import {
  SqlitePlaybackSourceTraceSink,
  type PhysicalCacheHit,
  type PlaybackSourceSong,
} from "./types";

export type PhysicalCacheLookupFn = (
  song: PlaybackSourceSong,
  qualityKey: string,
) => Promise<PhysicalCacheHit | null>;

let singletonResolver: PlaybackSourceResolver | null = null;
let externalPhysicalCacheLookup: PhysicalCacheLookupFn | null = null;

export function registerPlaybackSourcePhysicalCacheLookup(fn: PhysicalCacheLookupFn | null): void {
  externalPhysicalCacheLookup = fn;
}

export function getPlaybackSourceResolver(): PlaybackSourceResolver {
  if (singletonResolver) return singletonResolver;
  singletonResolver = new PlaybackSourceResolver({
    policyProvider: () =>
      parsePlaybackSourcePolicySnapshot(getCachedBootstrapSync()?.playbackSourceFallback),
    accessLevelProvider: () => getCurrentQualityAccessLevel(),
    isOriginalSourceEnabled: (source) =>
      canMusicSource(
        source,
        "play",
        getCachedBootstrapSync(),
        Boolean(getStartupServiceState().localMode),
      ),
    searchGateway: new DefaultPlaybackSourceSearchGateway(),
    singleUrlResolver: async (song, requestedQualityKey, allowSameSourceFallback) => {
      let effectiveQualityKey = "";
      const url = await resolveSingleSourcePlayableUrl(
        {
          source: song.source as any,
          id: song.id,
          urlParam: song.urlParam || song.id,
          qualityKey: requestedQualityKey ?? undefined,
          musicServiceExtra: song.musicServiceExtra,
          durationMs: song.durationMs ?? undefined,
          name: song.name,
          singer: song.artist,
          album: song.album,
        },
        {
          allowSameSourceFallback,
          onQuality: (key) => {
            effectiveQualityKey = key;
          },
        },
      );
      return {
        url,
        effectiveQualityKey: effectiveQualityKey || requestedQualityKey || undefined,
      };
    },
    lowestQualityKeySelector: (source, accessLevel) => {
      const bootstrap = getCachedBootstrapSync();
      const option = getLowestPlaybackOption(source, bootstrap);
      if (!option) return null;
      return isQualityKeyAllowed(source, option.key, accessLevel, bootstrap) ? option.key : null;
    },
    isQualityKeyAllowedForSource: (source, qualityKey, accessLevel) =>
      isQualityKeyAllowed(source, qualityKey, accessLevel, getCachedBootstrapSync()),
    physicalCacheLookup: async (song, qualityKey) => {
      if (!externalPhysicalCacheLookup) return null;
      return externalPhysicalCacheLookup(song, qualityKey);
    },
    matchCache: new PlaybackSourceMatchCache(SqlitePlaybackSourceMatchCacheStore),
    metadataResolver: new PlaybackSourceMetadataResolver({
      gateway: new DefaultPlaybackSourceMetadataGateway(),
      cache: new PlaybackSourceMetadataCache(new SqlitePlaybackSourceMetadataStore()),
    }),
    traceSink: SqlitePlaybackSourceTraceSink,
  });
  return singletonResolver;
}
