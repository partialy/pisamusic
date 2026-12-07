import type { PlaybackSourceMetadataCache } from "./metadataCache";
import type { PlaybackSourceMetadataGateway } from "./metadataGateway";
import { normalizeHex32, PlaybackSourceMetadataParser } from "./metadataParser";
import type {
  ArtistAliasResult,
  MetadataResolveOutcome,
  TrackMatchMetadata,
} from "./metadataTypes";
import { PlaybackSourceNormalizer } from "./normalizer";
import type { PlaybackSourceSong } from "./types";

export const METADATA_BUDGET_MS = 1_500;
export const ALIAS_BUDGET_MS = 800;
export const MAX_ALIAS_LOOKUP_IDS = 2;
const METADATA_SEARCH_LIMIT = 10;

async function withBudget<T>(promise: Promise<T>, timeoutMs: number): Promise<T> {
  if (timeoutMs <= 0) {
    throw new Error("metadata_budget_exhausted");
  }
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      promise,
      new Promise<T>((_resolve, reject) => {
        timer = setTimeout(() => reject(new Error("metadata_timeout")), timeoutMs);
      }),
    ]);
  } finally {
    if (timer) clearTimeout(timer);
  }
}

export class PlaybackSourceMetadataResolver {
  private readonly gateway: PlaybackSourceMetadataGateway;
  private readonly cache: PlaybackSourceMetadataCache;
  private readonly normalizer: PlaybackSourceNormalizer;
  private readonly parser: PlaybackSourceMetadataParser;
  private readonly clockMillis: () => number;
  private readonly inFlight = new Map<string, Promise<MetadataResolveOutcome>>();

  constructor(deps: {
    gateway: PlaybackSourceMetadataGateway;
    cache: PlaybackSourceMetadataCache;
    normalizer?: PlaybackSourceNormalizer;
    parser?: PlaybackSourceMetadataParser;
    clockMillis?: () => number;
  }) {
    this.gateway = deps.gateway;
    this.cache = deps.cache;
    this.normalizer = deps.normalizer ?? new PlaybackSourceNormalizer();
    this.parser = deps.parser ?? new PlaybackSourceMetadataParser(this.normalizer);
    this.clockMillis = deps.clockMillis ?? (() => Date.now());
  }

  async resolveOriginMetadata(
    song: PlaybackSourceSong,
    deadlineMs: number,
    accountScope = "anonymous",
  ): Promise<MetadataResolveOutcome> {
    const startedAt = this.clockMillis();
    if (song.source !== "kg") {
      return {
        metadata: this.localFallbackMetadata(song),
        cacheStatus: "NOT_NEEDED",
        elapsedMs: 0,
      };
    }

    const canonicalHash = normalizeHex32(song.urlParam || song.id);
    if (!canonicalHash) {
      return {
        metadata: this.localFallbackMetadata(song),
        cacheStatus: "IDENTITY_MISMATCH",
        elapsedMs: 0,
        failureReason: "invalid_origin_hash",
      };
    }

    const routeFp = this.gateway.routeFingerprint("kg");
    const hit = this.cache.readTrack("kg", routeFp, canonicalHash, accountScope, startedAt);
    if (hit) {
      const mixMismatch =
        Boolean(song.kgMixSongId?.trim()) &&
        Boolean(hit.kgMixSongId?.trim()) &&
        song.kgMixSongId!.trim() !== hit.kgMixSongId!.trim();
      if (!mixMismatch) {
        return {
          metadata: hit,
          cacheStatus: "CACHE_HIT",
          elapsedMs: Math.max(0, this.clockMillis() - startedAt),
        };
      }
    }

    if (!this.gateway.canFetchMetadata("kg")) {
      return {
        metadata: this.localFallbackMetadata(song, true),
        cacheStatus: "ERROR",
        elapsedMs: Math.max(0, this.clockMillis() - startedAt),
        failureReason: "metadata_gateway_unavailable",
      };
    }

    const failureKey = `track|kg|${accountScope}|${routeFp}|${canonicalHash}`;
    const cachedErr = this.cache.readFailure(failureKey, startedAt);
    if (cachedErr) {
      return {
        metadata: this.localFallbackMetadata(song, true),
        cacheStatus: "FAILURE_CACHED",
        elapsedMs: Math.max(0, this.clockMillis() - startedAt),
        failureReason: cachedErr,
      };
    }

    const remaining = Math.min(deadlineMs - startedAt, METADATA_BUDGET_MS);
    if (remaining <= 50) {
      return {
        metadata: this.localFallbackMetadata(song, true),
        cacheStatus: "TIMEOUT",
        elapsedMs: 0,
        failureReason: "metadata_budget_exhausted",
      };
    }

    const flightKey = `${accountScope}|${routeFp}|${canonicalHash}|${song.kgMixSongId ?? ""}`;
    const existing = this.inFlight.get(flightKey);
    if (existing) return existing;

    const promise = this.resolveTrackRemote(
      song,
      canonicalHash,
      routeFp,
      accountScope,
      startedAt,
      deadlineMs,
    ).finally(() => {
      this.inFlight.delete(flightKey);
    });
    this.inFlight.set(flightKey, promise);
    return promise;
  }

  private async resolveTrackRemote(
    song: PlaybackSourceSong,
    canonicalHash: string,
    routeFp: string,
    accountScope: string,
    startedAt: number,
    deadlineMs: number,
  ): Promise<MetadataResolveOutcome> {
    const metaDeadline = Math.min(deadlineMs, startedAt + METADATA_BUDGET_MS);
    let lastStatus: MetadataResolveOutcome["cacheStatus"] = "ERROR";
    let lastReason: string | null = null;

    const mixId = song.kgMixSongId?.trim();
    if (mixId && mixId !== "0") {
      const rem = metaDeadline - this.clockMillis();
      if (rem > 40) {
        try {
          const resp = await withBudget(this.gateway.fetchKrmAudio(mixId), rem);
          const parsed = this.parser.parseKrmAudio(resp, mixId, canonicalHash);
          if (parsed.ok) {
            const now = this.clockMillis();
            this.cache.writeTrack("kg", routeFp, canonicalHash, parsed.value, accountScope, now);
            return {
              metadata: parsed.value,
              cacheStatus: "MISS_FETCHED",
              elapsedMs: Math.max(0, now - startedAt),
            };
          }
          lastStatus = parsed.kind === "identity_mismatch" ? "IDENTITY_MISMATCH" : "ERROR";
          lastReason = parsed.reason;
        } catch (err) {
          const msg = err instanceof Error ? err.message : String(err);
          lastStatus = msg.includes("timeout") ? "TIMEOUT" : "ERROR";
          lastReason = msg;
        }
      } else {
        lastStatus = "TIMEOUT";
        lastReason = "krm_budget_exhausted";
      }
    }

    const searchRem = metaDeadline - this.clockMillis();
    const keyword = this.buildMetadataSearchKeyword(song);
    if (searchRem > 60 && keyword) {
      try {
        const items = await withBudget(
          this.gateway.searchKgForHash(keyword, METADATA_SEARCH_LIMIT),
          searchRem,
        );
        const parsed = this.parser.parseSearchExactHash(items, canonicalHash);
        if (parsed.ok) {
          const now = this.clockMillis();
          this.cache.writeTrack("kg", routeFp, canonicalHash, parsed.value, accountScope, now);
          return {
            metadata: parsed.value,
            cacheStatus: "MISS_FETCHED",
            elapsedMs: Math.max(0, now - startedAt),
          };
        }
        lastStatus = parsed.kind === "identity_mismatch" ? "IDENTITY_MISMATCH" : "ERROR";
        lastReason = parsed.reason;
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        lastStatus = msg.includes("timeout") ? "TIMEOUT" : "ERROR";
        lastReason = msg;
      }
    }

    const now = this.clockMillis();
    const reason = lastReason || "metadata_unavailable";
    this.cache.writeFailure(`track|kg|${accountScope}|${routeFp}|${canonicalHash}`, reason, now);
    return {
      metadata: this.localFallbackMetadata(song, true),
      cacheStatus: lastStatus,
      elapsedMs: Math.max(0, now - startedAt),
      failureReason: reason,
    };
  }

  async enrichArtistAliases(
    metadata: TrackMatchMetadata,
    targetAuthorIds: string[],
    deadlineMs: number,
    accountScope = "anonymous",
  ): Promise<{ metadata: TrackMatchMetadata; transientFailure: boolean }> {
    const ids = [...new Set(targetAuthorIds)].slice(0, MAX_ALIAS_LOOKUP_IDS);
    if (ids.length === 0 || !this.gateway.canFetchMetadata("kg")) {
      return { metadata, transientFailure: false };
    }
    const startedAt = this.clockMillis();
    const routeFp = this.gateway.routeFingerprint("kg");
    const resolvedByAuthorId = new Map<string, ArtistAliasResult>();
    const toFetch: Array<{ id: string; expectedName: string | null }> = [];
    let transientFailure = false;

    for (const id of ids) {
      const expectedName = metadata.artists.find((a) => a.sourceArtistId === id)?.name ?? null;
      const cached = this.cache.readArtist("kg", routeFp, id, accountScope, startedAt);
      if (cached) {
        resolvedByAuthorId.set(id, cached);
      } else {
        const failKey = `artist|kg|${accountScope}|${routeFp}|${id}`;
        if (this.cache.readFailure(failKey, startedAt)) {
          transientFailure = true;
        } else {
          toFetch.push({ id, expectedName });
        }
      }
    }

    if (toFetch.length > 0) {
      const remaining = Math.min(deadlineMs - startedAt, ALIAS_BUDGET_MS);
      if (remaining > 50) {
        try {
          const results = await withBudget(
            Promise.all(
              toFetch.map(async ({ id, expectedName }) => {
                try {
                  const resp = await this.gateway.fetchArtistDetail(id);
                  return { id, expectedName, resp, err: null as unknown };
                } catch (err) {
                  return { id, expectedName, resp: null, err };
                }
              }),
            ),
            remaining,
          );
          const now = this.clockMillis();
          for (const { id, expectedName, resp, err } of results) {
            if (err) {
              const msg = err instanceof Error ? err.message : String(err);
              this.cache.writeFailure(`artist|kg|${accountScope}|${routeFp}|${id}`, msg, now);
              transientFailure = true;
              continue;
            }
            const parsed = this.parser.parseArtistAliases(resp, id, expectedName);
            if (parsed.ok) {
              this.cache.writeArtist("kg", routeFp, id, parsed.value, accountScope, now);
              resolvedByAuthorId.set(id, parsed.value);
            } else {
              this.cache.writeFailure(
                `artist|kg|${accountScope}|${routeFp}|${id}`,
                parsed.reason,
                now,
              );
              transientFailure = true;
            }
          }
        } catch {
          transientFailure = true;
        }
      } else {
        transientFailure = true;
      }
    }

    if (resolvedByAuthorId.size === 0) {
      return {
        metadata: {
          ...metadata,
          transientEnrichmentFailure: Boolean(metadata.transientEnrichmentFailure || transientFailure),
        },
        transientFailure,
      };
    }

    const updatedArtists = metadata.artists.map((artist) => {
      const enriched = artist.sourceArtistId ? resolvedByAuthorId.get(artist.sourceArtistId) : undefined;
      if (!enriched) return artist;
      return {
        ...artist,
        aliases: [...new Set([...artist.aliases, ...enriched.aliases])],
        aliasEvidence: { ...artist.aliasEvidence, ...enriched.evidence },
      };
    });

    return {
      metadata: {
        ...metadata,
        artists: updatedArtists,
        transientEnrichmentFailure: Boolean(metadata.transientEnrichmentFailure || transientFailure),
      },
      transientFailure,
    };
  }

  private buildMetadataSearchKeyword(song: PlaybackSourceSong): string {
    const normTitle = this.normalizer.normalizeTitle(song.name);
    const core = normTitle.lowConfidenceCore || normTitle.baseTitle;
    const firstArtist = [...this.normalizer.normalizeArtists(song.artist)][0] ?? "";
    return [core, firstArtist].filter(Boolean).join(" ").trim();
  }

  private localFallbackMetadata(song: PlaybackSourceSong, transientFailure = false): TrackMatchMetadata {
    const normTitle = this.normalizer.normalizeTitle(song.name);
    const artists = [...this.normalizer.normalizeArtists(song.artist)].map((name) => ({
      name,
      aliases: [],
      aliasEvidence: {},
    }));
    const durationMs =
      typeof song.durationMs === "number" && song.durationMs > 0
        ? Math.round(song.durationMs)
        : typeof song.durationSec === "number" && song.durationSec > 0
          ? Math.round(song.durationSec * 1000)
          : null;
    const durationSec =
      typeof song.durationSec === "number" && song.durationSec > 0
        ? Math.round(song.durationSec)
        : durationMs !== null
          ? Math.max(1, Math.round(durationMs / 1000))
          : null;
    return {
      primaryTitle: normTitle.baseTitle || song.name.trim(),
      rawTitle: song.name,
      titleAliases: [],
      artists,
      featuredArtists: [...normTitle.featuredArtists],
      versionTokens: [...normTitle.versionTokens],
      partNumberTokens: [...normTitle.partNumberTokens],
      album: song.album?.trim() || null,
      durationMs,
      durationSec,
      kgMixSongId: song.kgMixSongId?.trim() || null,
      verifiedHashes: [],
      provenance: "LOCAL",
      identityVerified: false,
      transientEnrichmentFailure: transientFailure,
    };
  }
}
