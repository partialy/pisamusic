import { DatabaseSync } from "node:sqlite";
import { describe, expect, it } from "vitest";
import { migratePlaybackSourceTraces } from "../../database/playbackSourceTraceSchema";
import { PlaybackSourceTraceRepository } from "../../database/playbackSourceTraceRepository";
import { InMemoryPlaybackSourceMatchCacheStore, PlaybackSourceMatchCache } from "./matchCache";
import { PlaybackSourceMatcher } from "./matcher";
import { InMemoryPlaybackSourceMetadataStore, PlaybackSourceMetadataCache } from "./metadataCache";
import { type PlaybackSourceMetadataGateway } from "./metadataGateway";
import { PlaybackSourceMetadataParser } from "./metadataParser";
import { PlaybackSourceMetadataResolver } from "./metadataResolver";
import { PlaybackSourceNormalizer } from "./normalizer";
import { parsePlaybackSourcePolicySnapshot } from "./policy";
import { PlaybackSourceQueryPlanner } from "./queryPlanner";
import { PlaybackSourceResolver, type PlaybackSourceSearchGateway } from "./resolver";
import {
  InMemoryPlaybackSourceTraceSink,
  NoAvailableSourceError,
  PlaybackSourceTraceSanitizer,
  type PlaybackMatchCandidate,
  type PlaybackSourceSong,
} from "./types";

const originSong: PlaybackSourceSong = {
  id: "kg_origin_1",
  source: "kg",
  name: "晴天",
  artist: "周杰伦",
  durationSec: 269,
  availableForPlayback: true,
};

function makePolicy(overrides: {
  enabled?: boolean;
  mode?: "prefer" | "failure";
  sources?: string[];
} = {}) {
  return parsePlaybackSourcePolicySnapshot({
    schemaVersion: 1,
    revision: 7,
    rules: {
      kg: {
        enabled: overrides.enabled ?? true,
        mode: overrides.mode ?? "prefer",
        sources: overrides.sources ?? ["kw", "wy", "qq"],
        minMatchScore: 0.85,
        maxDurationDiffSec: 5,
        searchLimit: 10,
        matchCacheTtlSec: 604800,
        negativeCacheTtlSec: 600,
      },
    },
  });
}

describe("yixi playback source fallback & trace", () => {
  it("parses valid policy and rejects invalid rules safely", () => {
    const valid = makePolicy({ enabled: true, mode: "failure", sources: ["kw", "wy"] });
    expect(valid.revision).toBe(7);
    expect(valid.rules.kg?.enabled).toBe(true);
    expect(valid.rules.kg?.mode).toBe("failure");
    expect(valid.rules.kg?.sources).toEqual(["kw", "wy"]);

    const invalidSelf = parsePlaybackSourcePolicySnapshot({
      schemaVersion: 1,
      revision: 2,
      rules: {
        kg: {
          enabled: true,
          mode: "prefer",
          sources: ["kg", "kw"],
          minMatchScore: 0.85,
          maxDurationDiffSec: 5,
          searchLimit: 10,
          matchCacheTtlSec: 600,
          negativeCacheTtlSec: 60,
        },
      },
    });
    expect(invalidSelf.rules.kg).toBeUndefined();
  });

  it("matcher ranks candidates and captures structured rejection reasons", () => {
    const matcher = new PlaybackSourceMatcher(new PlaybackSourceNormalizer());
    const candidates: PlaybackMatchCandidate[] = [
      {
        stableId: "kw_1",
        source: "kw",
        playRef: "1",
        title: "晴天 (DJ版)",
        artist: "周杰伦",
        durationSec: 269,
        routeIdentity: "r",
        searchIndex: 0,
      },
      {
        stableId: "kw_2",
        source: "kw",
        playRef: "2",
        title: "晴天",
        artist: "周杰伦",
        durationSec: 310,
        routeIdentity: "r",
        searchIndex: 1,
      },
      {
        stableId: "kw_3",
        source: "kw",
        playRef: "3",
        title: "晴天",
        artist: "其他歌手",
        durationSec: 269,
        routeIdentity: "r",
        searchIndex: 2,
      },
      {
        stableId: "kw_4",
        source: "kw",
        playRef: "4",
        title: "晴天",
        artist: "周杰伦",
        durationSec: 268,
        routeIdentity: "r",
        searchIndex: 3,
      },
    ];

    const diag = matcher.rankCandidatesWithDiagnostics(originSong, candidates, 0.85, 5);
    expect(diag.qualified).toHaveLength(1);
    expect(diag.qualified[0]?.candidate.playRef).toBe("4");
    expect(diag.rejected.map((r) => r.reason)).toEqual([
      "strong_version_conflict",
      "duration_diff_exceeded",
      "artist_sim_below_min",
    ]);
  });

  it("records full multi-source trace with top 3 rejected samples and query-stripped urlHost", async () => {
    const sink = new InMemoryPlaybackSourceTraceSink();
    const gateway: PlaybackSourceSearchGateway = {
      canSearchAndPlay: () => true,
      routeFingerprint: (s) => `fp_${s}`,
      async search(source) {
        if (source === "kw") {
          return [
            { stableId: "kw1", source: "kw", playRef: "kw1", title: "晴天 (DJ)", artist: "周杰伦", durationSec: 269, routeIdentity: "r", searchIndex: 0 },
            { stableId: "kw2", source: "kw", playRef: "kw2", title: "晴天", artist: "周杰伦", durationSec: 295, routeIdentity: "r", searchIndex: 1 },
            { stableId: "kw3", source: "kw", playRef: "kw3", title: "晴天", artist: "林俊杰", durationSec: 269, routeIdentity: "r", searchIndex: 2 },
            { stableId: "kw4", source: "kw", playRef: "kw4", title: "晴天", artist: "李荣浩", durationSec: 269, routeIdentity: "r", searchIndex: 3 },
          ];
        }
        if (source === "wy") {
          return [
            { stableId: "wy1", source: "wy", playRef: "wy1", title: "晴天", artist: "周杰伦", durationSec: 269, routeIdentity: "r", searchIndex: 0 },
          ];
        }
        return [];
      },
    };

    // Disabled policy writes nothing
    const disabledResolver = new PlaybackSourceResolver({
      policyProvider: () => makePolicy({ enabled: false }),
      accessLevelProvider: () => "account",
      isOriginalSourceEnabled: () => true,
      searchGateway: gateway,
      singleUrlResolver: async () => ({ url: "https://cdn.test/kg.mp3?sign=secret" }),
      lowestQualityKeySelector: () => "kw:standard",
      isQualityKeyAllowedForSource: () => true,
      matchCache: new PlaybackSourceMatchCache(new InMemoryPlaybackSourceMatchCacheStore()),
      traceSink: sink,
    });
    await disabledResolver.resolve({ song: originSong });
    expect(sink.snapshot()).toHaveLength(0);

    // Enabled policy switches to WY and captures KW rejected samples
    const enabledResolver = new PlaybackSourceResolver({
      policyProvider: () => makePolicy({ enabled: true }),
      accessLevelProvider: () => "account",
      isOriginalSourceEnabled: () => true,
      searchGateway: gateway,
      singleUrlResolver: async (song) => ({
        url: `https://cdn.test/${song.source}.mp3?token=secret123`,
        effectiveQualityKey: song.source === "wy" ? "wy-level:standard" : "kg:128",
      }),
      lowestQualityKeySelector: (src) => (src === "wy" ? "wy-level:standard" : `${src}:standard`),
      isQualityKeyAllowedForSource: () => true,
      matchCache: new PlaybackSourceMatchCache(new InMemoryPlaybackSourceMatchCacheStore()),
      traceSink: sink,
    });

    const resolved = await enabledResolver.resolve({
      song: originSong,
      triggerReason: "cdn_recovery",
    });
    expect(resolved.isSwitched).toBe(true);
    expect(resolved.actualSong.source).toBe("wy");

    const traces = sink.snapshot();
    expect(traces).toHaveLength(1);
    const trace = traces[0]!;
    expect(trace.triggerReason).toBe("cdn_recovery");
    expect(trace.enteredFallback).toBe(true);
    expect(trace.finalOutcome).toBe("switched_success");
    expect(trace.actualSource).toBe("wy");
    expect(trace.qqInfoJson).toBeNull();
    expect(trace.kgInfoJson).toBeNull();

    const kwJson = JSON.parse(trace.kwInfoJson!);
    expect(kwJson.status).toBe("no_match");
    expect(kwJson.match.rejectedSample).toHaveLength(3);
    expect(kwJson.match.rejectedSample[0].reason).toBe("strong_version_conflict");

    const wyJson = JSON.parse(trace.wyInfoJson!);
    expect(wyJson.status).toBe("success");
    expect(wyJson.urlAttempts[0].urlHost).toBe("https://cdn.test/wy.mp3");
  });

  it("handles listen-together skip, physical cache hit, and exhaustion outcomes", async () => {
    const sink = new InMemoryPlaybackSourceTraceSink();
    const emptyGateway: PlaybackSourceSearchGateway = {
      canSearchAndPlay: () => true,
      routeFingerprint: (s) => `fp_${s}`,
      search: async () => [],
    };

    const ltResolver = new PlaybackSourceResolver({
      policyProvider: () => makePolicy({ enabled: true }),
      accessLevelProvider: () => "account",
      isOriginalSourceEnabled: () => true,
      searchGateway: emptyGateway,
      singleUrlResolver: async () => ({ url: "https://cdn.test/kg.mp3" }),
      lowestQualityKeySelector: () => "kw:standard",
      isQualityKeyAllowedForSource: () => true,
      matchCache: new PlaybackSourceMatchCache(new InMemoryPlaybackSourceMatchCacheStore()),
      traceSink: sink,
    });
    await ltResolver.resolve({ song: originSong, listenTogetherActive: true });
    const ltTrace = sink.snapshot().at(-1)!;
    expect(ltTrace.enteredFallback).toBe(false);
    expect(ltTrace.skipReason).toBe("listen_together_active");
    expect(ltTrace.finalOutcome).toBe("skipped_listen_together");

    // Exhaustion
    const failResolver = new PlaybackSourceResolver({
      policyProvider: () => makePolicy({ enabled: true }),
      accessLevelProvider: () => "account",
      isOriginalSourceEnabled: () => true,
      searchGateway: emptyGateway,
      singleUrlResolver: async () => {
        throw new Error("upstream failed");
      },
      lowestQualityKeySelector: () => "kw:standard",
      isQualityKeyAllowedForSource: () => true,
      matchCache: new PlaybackSourceMatchCache(new InMemoryPlaybackSourceMatchCacheStore()),
      traceSink: sink,
    });
    await expect(failResolver.resolve({ song: originSong })).rejects.toBeInstanceOf(NoAvailableSourceError);
    const failTrace = sink.snapshot().at(-1)!;
    expect(failTrace.enteredFallback).toBe(true);
    expect(failTrace.finalOutcome).toBe("no_available_source");
    expect(failTrace.failedStage).toBeTruthy();
  });

  it("sqlite repository trims traces to 500 evicting uploaded records first and sanitizes URLs", () => {
    const db = new DatabaseSync(":memory:");
    migratePlaybackSourceTraces(db);
    const repo = new PlaybackSourceTraceRepository(db);

    for (let i = 1; i <= 505; i += 1) {
      repo.insertTrace({
        traceId: `trace-${i}`,
        occurredAt: i * 1000,
        triggerReason: "initial",
        policyRevision: 1,
        policyMode: "prefer",
        enteredFallback: true,
        tryOrder: "kw,wy,qq,kg",
        originSource: "kg",
        originSongId: `song-${i}`,
        originTitle: `Title ${i}`,
        originArtist: "Artist",
        originInfoJson: "{}",
        finalOutcome: "switched_success",
        isSwitched: true,
        fromMatchCache: false,
        fromPhysicalCache: false,
        totalDurationMs: 120,
        timelineJson: "[]",
        isUploaded: i <= 10,
        uploadedAt: i <= 10 ? 9999 : null,
      });
    }

    expect(repo.totalTraceCount()).toBe(500);
    expect(repo.pendingTraceCount()).toBe(495);

    const pending = repo.listPendingTraces(5);
    expect(pending[0]?.traceId).toBe("trace-11");

    const marked = repo.markTracesUploaded(["trace-11", "trace-12"], 88888);
    expect(marked).toBe(2);
    expect(repo.pendingTraceCount()).toBe(493);

    expect(
      PlaybackSourceTraceSanitizer.stripUrlQuery("https://cdn.test/a.mp3?sign=xyz&exp=123"),
    ).toBe("https://cdn.test/a.mp3");
    db.close();
  });

  it("V2 解析 KRM/别名/精确 hash 并通过 Mellow↔멜로우 且硬拒绝 JAMIE 与片段", async () => {
    const krmSample = {
      status: 1,
      error_code: 0,
      data: [
        {
          __status: 1,
          extra: {
            ori_audio_name: "죽을 만큼 아파서",
            translated_name: "死一样的痛苦",
            suffix_audio_name: "Feat. 멜로우",
          },
          authors: [
            { base: { author_id: 17041, author_name: "MC 몽" } },
            { base: { author_id: 96582, author_name: "Mellow" } },
          ],
          base: {
            album_audio_id: 60576270,
            songname: "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
            author_name: "MC 몽、Mellow",
            album_name: "블루브랜드  Trauma Part 2",
          },
          audio_info: {
            timelength: 269531,
            hash: "975683AC7C56CCE1467F8B5F018CE867",
            hash_320: "E61D7B4F12B44FA6D5E4B7F9AF340585",
          },
        },
      ],
    };
    const artistSample = {
      status: 1,
      error_code: 0,
      data: {
        author_id: "96582",
        author_name: "Mellow",
        long_intro: [{ title: "基本资料", content: "中文名：高敏爱\n外文名：멜로우\n国籍：韩国" }],
      },
    };

    const normalizer = new PlaybackSourceNormalizer();
    const parser = new PlaybackSourceMetadataParser(normalizer);
    const krmParsed = parser.parseKrmAudio(krmSample, "60576270", "e61d7b4f12b44fa6d5e4b7f9af340585");
    expect(krmParsed.ok).toBe(true);
    if (!krmParsed.ok) return;

    const aliasParsed = parser.parseArtistAliases(artistSample, "96582", "Mellow");
    expect(aliasParsed.ok).toBe(true);
    if (!aliasParsed.ok) return;
    expect(aliasParsed.value.aliases).toContain("멜로우");

    const planner = new PlaybackSourceQueryPlanner(normalizer);
    const queries = planner.planQueries(
      {
        id: "975683AC7C56CCE1467F8B5F018CE867",
        source: "kg",
        name: "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
        artist: "MC 몽、Mellow",
      },
      krmParsed.value,
    );
    expect(queries).toEqual(["죽을 만큼 아파서 MC 몽", "死一样的痛苦 MC 몽"]);

    // 验证 7 天与 60s 元数据缓存
    const metaCache = new PlaybackSourceMetadataCache(new InMemoryPlaybackSourceMetadataStore());
    metaCache.writeTrack("kg", "r1", "975683AC7C56CCE1467F8B5F018CE867", krmParsed.value, "anon", 1_000);
    metaCache.writeFailure("f1", "err", 1_000);
    expect(metaCache.readTrack("kg", "r1", "975683ac7c56cce1467f8b5f018ce867", "anon", 2_000)).not.toBeNull();
    expect(metaCache.readFailure("f1", 62_000)).toBeNull();
    expect(
      metaCache.readTrack(
        "kg",
        "r1",
        "975683ac7c56cce1467f8b5f018ce867",
        "anon",
        1_000 + PlaybackSourceMetadataCache.TRACK_TTL_MS + 1,
      ),
    ).toBeNull();

    // 验证 Matcher V2 拒绝 JAMIE 与 129s 片段
    const matcher = new PlaybackSourceMatcher(normalizer);
    const songWithMix: PlaybackSourceSong = {
      id: "975683AC7C56CCE1467F8B5F018CE867",
      source: "kg",
      name: "죽을 만큼 아파서 (死一样的痛苦)(Feat. 멜로우)",
      artist: "MC 몽、Mellow",
      durationSec: 270,
      kgMixSongId: "60576270",
      availableForPlayback: true,
    };
    const jamieEval = matcher.evaluateCandidate(
      songWithMix,
      {
        stableId: "kg_jamie",
        source: "qq",
        playRef: "jamie",
        title: "죽을 만큼 아파서",
        artist: "MC 몽、JAMIE",
        durationSec: 270,
        routeIdentity: "r",
        searchIndex: 0,
      },
      0.85,
      10,
      krmParsed.value,
    );
    expect(jamieEval.qualified).toBe(false);
    if (!jamieEval.qualified) {
      expect(jamieEval.rejected.reason).toBe("artist_identity_conflict");
    }

    const clipEval = matcher.evaluateCandidate(
      songWithMix,
      {
        stableId: "qq_clip",
        source: "qq",
        playRef: "clip",
        title: "죽을 만큼 아파서",
        artist: "MC 몽、Mellow",
        durationSec: 129,
        routeIdentity: "r",
        searchIndex: 1,
      },
      0.85,
      10,
      krmParsed.value,
    );
    expect(clipEval.qualified).toBe(false);
    if (!clipEval.qualified) {
      expect(clipEval.rejected.reason).toBe("duration_diff_exceeded");
    }

    // 验证 Resolver V2 懒查官方别名重排通过并输出 Trace V2 字段
    let artistCalls = 0;
    const metaGateway: PlaybackSourceMetadataGateway = {
      canFetchMetadata: (s) => s === "kg",
      routeFingerprint: () => "meta_kg",
      fetchKrmAudio: async () => krmSample,
      searchKgForHash: async () => [],
      fetchArtistDetail: async () => {
        artistCalls += 1;
        return artistSample;
      },
    };
    const metaResolver = new PlaybackSourceMetadataResolver({
      gateway: metaGateway,
      cache: new PlaybackSourceMetadataCache(new InMemoryPlaybackSourceMetadataStore()),
      normalizer,
      clockMillis: () => 10_000,
    });
    const traceSink = new InMemoryPlaybackSourceTraceSink();
    const searchGateway: PlaybackSourceSearchGateway = {
      canSearchAndPlay: (s) => s === "kw",
      routeFingerprint: (s) => `route_${s}`,
      search: async () => [
        {
          stableId: "kw_real",
          source: "kw",
          playRef: "kw_real",
          title: "죽을 만큼 아파서 (Feat. 멜로우)",
          artist: "MC몽",
          durationSec: 270,
          routeIdentity: "route_kw",
          searchIndex: 0,
        },
      ],
    };
    const resolver = new PlaybackSourceResolver({
      policyProvider: () => makePolicy({ sources: ["kw"] }),
      accessLevelProvider: () => "vip",
      isOriginalSourceEnabled: () => false,
      searchGateway,
      singleUrlResolver: async (s) => ({ url: `https://cdn.test/${s.id}.mp3` }),
      lowestQualityKeySelector: () => "kw:standard",
      isQualityKeyAllowedForSource: () => true,
      matchCache: new PlaybackSourceMatchCache(new InMemoryPlaybackSourceMatchCacheStore(), () => 10_000),
      matcher,
      normalizer,
      metadataResolver: metaResolver,
      queryPlanner: planner,
      clockMillis: () => 10_000,
      traceSink,
    });

    const resolved = await resolver.resolve({ song: songWithMix });
    expect(resolved.actualSong.source).toBe("kw");
    expect(resolved.actualSong.id).toBe("kw_real");
    expect(artistCalls).toBe(1);

    const traces = traceSink.snapshot();
    expect(traces.length).toBe(1);
    const originJson = JSON.parse(traces[0].originInfoJson);
    expect(originJson.matchingMetadata.source).toBe("KG_KRM");
    const kwJson = JSON.parse(traces[0].kwInfoJson ?? "{}");
    expect(kwJson.searchAttempts.length).toBe(1);
    expect(kwJson.match.selected[0].aliasEvidence.length).toBeGreaterThan(0);
  });
});
