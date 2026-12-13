import {
  canMusicSource,
  getKuwoRouteConfig,
  getMusicServiceBaseUrl,
} from "../../../src/musicQuality/musicSourceRuntime";
import { getCachedBootstrapSync, getStartupServiceState } from "../../system/systemClient";
import { searchMusic } from "../musicService";
import { sha256Hex } from "./policy";
import type { PlaybackSourceSearchGateway } from "./resolver";
import type { FallbackCandidateSource, PlaybackMatchCandidate } from "./types";

export class DefaultPlaybackSourceSearchGateway implements PlaybackSourceSearchGateway {
  canSearchAndPlay(source: FallbackCandidateSource): boolean {
    const bootstrap = getCachedBootstrapSync();
    const localMode = Boolean(getStartupServiceState().localMode);
    if (localMode) return false;
    if (!canMusicSource(source, "play", bootstrap, false)) return false;
    if (!canMusicSource(source, "search", bootstrap, false)) return false;
    if (source === "kw") {
      return getKuwoRouteConfig(bootstrap).musicServiceSearch;
    }
    return true;
  }

  routeFingerprint(source: FallbackCandidateSource): string {
    const bootstrap = getCachedBootstrapSync();
    const msBase = getMusicServiceBaseUrl(source, bootstrap) ?? "";
    const routeTag = source === "kw" ? "music-service" : source;
    return sha256Hex(`${source}|${routeTag}|${msBase}`);
  }

  async search(
    source: FallbackCandidateSource,
    keyword: string,
    limit: number,
  ): Promise<PlaybackMatchCandidate[]> {
    const routeId = this.routeFingerprint(source);
    const response: any = await searchMusic({
      source,
      keywords: keyword,
      page: 1,
      pageSize: limit,
      preview: true,
      ...(source === "kw" ? { searchRoute: "music-service" as const } : {}),
    });

    if (source === "kw" || source === "qq" || source === "kg-lite") {
      const items = Array.isArray(response?.items) ? response.items : [];
      const candidates: PlaybackMatchCandidate[] = [];
      items.forEach((item: any, index: number) => {
        const playRef = String(item?.urlParam || item?.id || "").trim();
        const title = String(item?.name || "").trim();
        if (!playRef || !title) return;
        const rawDuration = Number(item?.durationMs ?? item?.duration ?? 0);
        const durationMs = Number.isFinite(rawDuration) && rawDuration > 0 ? Math.round(rawDuration) : null;
        const durationSec = durationMs !== null ? Math.max(1, Math.round(durationMs / 1000)) : null;
        candidates.push({
          stableId: `${source}_${playRef}`,
          source,
          playRef,
          title,
          artist: String(item?.singer || "").trim(),
          durationSec,
          durationMs,
          album: typeof item?.album === "string" && item.album.trim() ? item.album.trim() : null,
          musicServiceExtra:
            item?.musicServiceExtra && typeof item.musicServiceExtra === "object"
              ? item.musicServiceExtra
              : undefined,
          routeIdentity: routeId,
          searchIndex: index,
        });
      });
      return candidates;
    }

    if (source === "wy") {
      const songs = Array.isArray(response?.result?.songs) ? response.result.songs : [];
      const candidates: PlaybackMatchCandidate[] = [];
      songs.forEach((item: any, index: number) => {
        const playRef = item?.id !== undefined && item?.id !== null ? String(item.id).trim() : "";
        const title = String(item?.name || "").trim();
        if (!playRef || !title) return;
        const artistsRaw = Array.isArray(item?.ar)
          ? item.ar
          : Array.isArray(item?.artists)
            ? item.artists
            : [];
        const structuredArtists = artistsRaw
          .map((a: any) => (typeof a?.name === "string" ? a.name.trim() : ""))
          .filter(Boolean);
        const artist = structuredArtists.join(" / ");
        const albumName =
          typeof item?.al?.name === "string"
            ? item.al.name.trim()
            : typeof item?.album?.name === "string"
              ? item.album.name.trim()
              : "";
        const rawDuration = Number(item?.dt ?? item?.duration ?? 0);
        const durationMs = Number.isFinite(rawDuration) && rawDuration > 0 ? Math.round(rawDuration) : null;
        const durationSec = durationMs !== null ? Math.max(1, Math.round(durationMs / 1000)) : null;
        candidates.push({
          stableId: `wy_${playRef}`,
          source: "wy",
          playRef,
          title,
          artist,
          structuredArtists: structuredArtists.length > 0 ? structuredArtists : undefined,
          durationSec,
          durationMs,
          album: albumName || null,
          routeIdentity: routeId,
          searchIndex: index,
        });
      });
      return candidates;
    }

    return [];
  }
}
