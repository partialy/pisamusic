import { beforeEach, describe, expect, it, vi } from "vitest";
import type { BootstrapConfigLike } from "../../src/musicQuality/musicSourceRuntime";

const mockState = vi.hoisted(() => ({
  bootstrap: null as BootstrapConfigLike | null,
  localMode: false,
  identityRev: 1,
  session: {
    loggedIn: true,
    token: "tok-1",
    expiresAt: Date.now() + 60_000,
    user: { id: "u-1", vip: true, vipLevel: 1 },
  },
  requestSignedGateway: vi.fn(),
  requestPlaybackLinkPost: vi.fn(),
  requestMusicReadonlyProxy: vi.fn(),
}));

vi.mock("../account/accountIdentity", () => ({
  identityRevision: () => mockState.identityRev,
  currentAuthAttempt: () => 1,
}));

vi.mock("../system/systemClient", () => ({
  getCachedBootstrapSync: () => mockState.bootstrap,
  getStartupServiceState: () => ({ localMode: mockState.localMode, reason: "", deviceId: "dev-1" }),
  getAccountSession: () => mockState.session,
  requestSignedGateway: (...args: unknown[]) => mockState.requestSignedGateway(...args),
}));

vi.mock("../requestCache/cacheManager", () => ({
  publicRequestCache: {
    load: async (
      _op: string,
      _ns: string,
      _params: unknown,
      _valid: unknown,
      loader: () => Promise<unknown>,
    ) => loader(),
  },
}));

vi.mock("./playbackLinkClient", () => ({
  requestPlaybackLinkPost: (...args: unknown[]) => mockState.requestPlaybackLinkPost(...args),
  requestMusicReadonlyProxy: (...args: unknown[]) => mockState.requestMusicReadonlyProxy(...args),
}));

import {
  canMusicSource,
  canShareOnlineSong,
  getKgLiteServiceBaseUrl,
  getMusicServiceBaseUrl,
  LISTEN_TOGETHER_ALLOWED_SOURCES,
  sanitizeBootstrapForRenderer,
  sanitizeMusicServiceExtra,
} from "../../src/musicQuality/musicSourceRuntime";
import {
  canQualityOptionDownload,
  getVisibleQualityOptions,
  KG_LITE_CATALOG,
} from "../../src/musicQuality/musicQualityPolicy";
import { applyKgLiteQualityStates } from "../../src/musicQuality/kgLiteQualityPanel";
import { parseQualityKey, toSourceQualityParams } from "./quality";
import { createMediaCacheKey } from "../mediaCache/cacheKey";
import {
  buildKgLitePlaybackRequestBody,
  clearKgLiteQualitiesCache,
  extractKgLiteMediaUrl,
  fetchKgLiteSongQualities,
  parseKgLiteQualitiesResponse,
  parseKgLiteSearchResponse,
  resolveKgLitePlaybackUrl,
  searchKgLiteSongs,
} from "./kgLiteClient";

const SAMPLE_HASH = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4";
const mkUrl = (proto: "http" | "https", host: string, p = "") => `${proto}://${host}${p}`;
const KG_LITE_BASE = mkUrl("https", "kglite.local.test", "/kg-lite-service");
const KG_LITE_BASE_2 = mkUrl("https", "kglite2.local.test", "/kg-lite-service");
const MS_BASE = mkUrl("https", "ms.local.test");
const KG_BASE = mkUrl("https", "kg.local.test");

function makeBootstrap(overrides?: {
  enabled?: boolean;
  serviceBaseUrl?: string | null;
  capabilities?: string[];
  msBaseUrl?: string;
  kgBaseUrl?: string;
}): BootstrapConfigLike {
  return {
    endpoints: {
      msBaseUrl: overrides?.msBaseUrl ?? MS_BASE,
      kgBaseUrl: overrides?.kgBaseUrl ?? KG_BASE,
    },
    musicSources: {
      sources: {
        "kg-lite": {
          enabled: overrides?.enabled ?? true,
          trial: false,
          capabilities: overrides?.capabilities ?? ["search", "play", "quality"],
          serviceBaseUrl: overrides && "serviceBaseUrl" in overrides
            ? overrides.serviceBaseUrl
            : `${KG_LITE_BASE}/`,
        },
      },
    },
    playbackQuality: {
      nonVipQualityCount: 1,
    },
  };
}

beforeEach(() => {
  mockState.bootstrap = makeBootstrap();
  mockState.localMode = false;
  mockState.identityRev = 1;
  mockState.session = {
    loggedIn: true,
    token: "tok-1",
    expiresAt: Date.now() + 60_000,
    user: { id: "u-1", vip: true, vipLevel: 1 },
  };
  mockState.requestSignedGateway.mockReset();
  mockState.requestPlaybackLinkPost.mockReset();
  mockState.requestMusicReadonlyProxy.mockReset();
  clearKgLiteQualitiesCache();
});

describe("kg-lite source runtime & renderer bootstrap sanitization", () => {
  it("reads only sources['kg-lite'].serviceBaseUrl and never falls back to msBaseUrl or kgBaseUrl", () => {
    const emptyEndpoint = makeBootstrap({ serviceBaseUrl: "" });
    expect(getKgLiteServiceBaseUrl(emptyEndpoint)).toBeNull();
    expect(getMusicServiceBaseUrl("kg-lite", emptyEndpoint)).toBeNull();
    expect(canMusicSource("kg-lite", "search", emptyEndpoint)).toBe(true);
    expect(canMusicSource("kg-lite", "play", emptyEndpoint)).toBe(false);
    expect(canMusicSource("kg-lite", "download", emptyEndpoint)).toBe(false);
    expect(canMusicSource("kg-lite", "quality", emptyEndpoint)).toBe(true);

    const configured = makeBootstrap({ serviceBaseUrl: `${KG_LITE_BASE}/` });
    expect(getKgLiteServiceBaseUrl(configured)).toBe(`${KG_LITE_BASE}/`);
    expect(canMusicSource("kg-lite", "search", configured)).toBe(true);
    expect(canMusicSource("kg-lite", "play", configured)).toBe(true);
    expect(canMusicSource("kg-lite", "quality", configured)).toBe(true);
    expect(canMusicSource("kg-lite", "download", configured)).toBe(false);
    expect(canMusicSource("kg-lite", "lyrics", configured)).toBe(false);
    expect(canMusicSource("kg-lite", "favorite", configured)).toBe(false);
    expect(canMusicSource("kg-lite", "playlist", configured)).toBe(false);
    expect(canShareOnlineSong("kg-lite", SAMPLE_HASH, configured)).toBe(false);
    expect(LISTEN_TOGETHER_ALLOWED_SOURCES).toContain("kg-lite");
  });

  it("strips serviceBaseUrl in sanitizeBootstrapForRenderer while preserving renderer capability state", () => {
    const gatewaySign = { secret: "fixture-secret", as: "fixture-scope" };
    const raw = { ...makeBootstrap({ serviceBaseUrl: `${KG_LITE_BASE}/` }), gatewaySign };
    const sanitized = sanitizeBootstrapForRenderer(raw);
    expect(sanitized).not.toHaveProperty("gatewaySign");
    expect(raw.gatewaySign).toBe(gatewaySign);
    expect(sanitizeBootstrapForRenderer({ endpoints: {}, gatewaySign })).not.toHaveProperty("gatewaySign");
    const kgLiteCfg = sanitized.musicSources?.sources?.["kg-lite"];
    expect(kgLiteCfg?.serviceBaseUrl).toBeUndefined();
    expect(kgLiteCfg?.endpointConfigured).toBe(true);
    expect(kgLiteCfg?.enabled).toBe(true);
    expect(canMusicSource("kg-lite", "search", sanitized)).toBe(true);

    const noUrl = sanitizeBootstrapForRenderer(makeBootstrap({ enabled: true, serviceBaseUrl: "" }));
    expect(noUrl.musicSources?.sources?.["kg-lite"]?.endpointConfigured).toBe(false);
    expect(noUrl.musicSources?.sources?.["kg-lite"]?.enabled).toBe(true);
    expect(canMusicSource("kg-lite", "search", noUrl)).toBe(true);
    expect(canMusicSource("kg-lite", "play", noUrl)).toBe(false);
  });

  it("enables the core song actions through the source capability matrix", () => {
    const configured = makeBootstrap({ capabilities: ["search", "play", "quality", "download", "lyrics", "favorite", "playlist", "share"] });
    const renderer = sanitizeBootstrapForRenderer(configured);
    expect(canMusicSource("kg-lite", "download", renderer)).toBe(true);
    expect(canMusicSource("kg-lite", "lyrics", renderer)).toBe(true);
    expect(canShareOnlineSong("kg-lite", SAMPLE_HASH, renderer)).toBe(true);
    expect(canShareOnlineSong("kg-lite", "invalid-hash", renderer)).toBe(false);
    expect(canMusicSource("kg-lite", "favorite", renderer)).toBe(true);
    expect(canMusicSource("kg-lite", "playlist", renderer)).toBe(true);
    expect(canMusicSource("kg-lite", "playlistTracks", renderer)).toBe(false);
  });

  it("whitelists only album_id and album_audio_id in musicServiceExtra", () => {
    expect(sanitizeMusicServiceExtra("kg-lite", {
      album_id: "960327",
      album_audio_id: 32069214,
      audio_id: "should-strip",
      bad: "x",
    })).toEqual({
      album_id: "960327",
      album_audio_id: "32069214",
    });
  });
});

describe("kg-lite search parsing and direct gateway request", () => {
  it("maps FileHash, AlbumID and MixSongID (never Audioid/AlbumAudioID) and converts Duration seconds to ms", () => {
    const coverTpl = mkUrl("https", "img.local.test", "/stdmusic/{size}/20200101.jpg");
    const parsed = parseKgLiteSearchResponse({
      status: 1,
      error_code: 0,
      data: {
        total: 40,
        lists: [
          {
            FileHash: SAMPLE_HASH,
            HQ: { Hash: "ffffffffffffffffffffffffffffffff" },
            SQ: { Hash: "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee" },
            OriSongName: "稻香",
            Suffix: "",
            SingerName: "周杰伦",
            AlbumName: "魔杰座",
            AlbumID: "960327",
            MixSongID: 32069214,
            Audioid: 999999,
            AlbumAudioID: 888888,
            Duration: 223,
            Image: coverTpl,
            PayType: 3,
          },
          {
            FileHash: "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            SongName: "K.265",
            SingerName: "Mozart",
            AlbumName: "",
            AlbumID: "",
            MixSongID: "10086",
            Duration: 180,
            Image: "",
            PayType: 0,
          },
        ],
      },
    }, 1, 20);

    expect(parsed.route).toBe("kg-lite");
    expect(parsed.total).toBe(40);
    expect(parsed.hasMore).toBe(true);
    expect(parsed.items[0]).toMatchObject({
      id: SAMPLE_HASH,
      urlParam: SAMPLE_HASH,
      source: "kg-lite",
      name: "稻香",
      singer: "周杰伦",
      album: "魔杰座",
      duration: 223_000,
      durationMs: 223_000,
      vip: true,
      musicServiceExtra: { album_id: "960327", album_audio_id: "32069214" },
    });
    expect(parsed.items[1]?.musicServiceExtra).toEqual({ album_audio_id: "10086" });
  });

  it("rejects out-of-range pagination status=1 error_code=152", () => {
    expect(() => parseKgLiteSearchResponse({
      status: 1,
      error_code: 152,
      error_msg: "page out of range",
    }, 9999, 20)).toThrow(/152|page out of range/);
  });

  it("calls signed gateway directly on kg-lite serviceBaseUrl and fails when endpoint is missing", async () => {
    mockState.requestSignedGateway.mockResolvedValue({
      status: 1,
      error_code: 0,
      data: { total: 1, lists: [{ FileHash: SAMPLE_HASH, SongName: "K.265", SingerName: "Mozart", Duration: 120, MixSongID: 12345 }] },
    });

    const result = await searchKgLiteSongs("K.265", 2, 10);
    expect(result.items).toHaveLength(1);
    expect(mockState.requestSignedGateway).toHaveBeenCalledTimes(1);
    const calledUrl = String(mockState.requestSignedGateway.mock.calls[0]?.[0] ?? "");
    expect(calledUrl).toContain(`${KG_LITE_BASE}/search?`);
    expect(calledUrl).toContain("type=song");
    expect(calledUrl).toContain("page=2");
    expect(calledUrl).toContain("pagesize=10");

    mockState.bootstrap = makeBootstrap({ serviceBaseUrl: "" });
    await expect(searchKgLiteSongs("稻香", 1, 20)).rejects.toThrow(/未启用|未配置/);
  });
});

describe("kg-lite quality catalog, 4-state panel mapper and on-demand fetch", () => {
  it("supports downloading the twelve fixed kg-lite tiers and parses their quality keys", () => {
    expect(KG_LITE_CATALOG).toHaveLength(12);
    expect(KG_LITE_CATALOG.every((opt) => canQualityOptionDownload("kg-lite", opt))).toBe(true);
    expect(getVisibleQualityOptions("kg-lite", "vip", mockState.bootstrap, true).map(option => option.key))
      .toEqual(KG_LITE_CATALOG.map(option => option.key));
    expect(parseQualityKey("kg-lite:unknown", mockState.bootstrap)).toBeNull();
    expect(parseQualityKey("kg-lite:flac", mockState.bootstrap)).toEqual({ kind: "kg-lite", quality: "flac" });
    expect(toSourceQualityParams({ source: "kg-lite", qualityKey: "kg-lite:viper_clear" }, mockState.bootstrap))
      .toEqual({ quality: "viper_clear" });
  });

  it("maps available/locked/missing/unknown states and falls back to unknown on error", () => {
    const vipOptions = getVisibleQualityOptions("kg-lite", "vip", mockState.bootstrap, false);
    const mapped = applyKgLiteQualityStates(vipOptions, {
      songId: SAMPLE_HASH,
      qualities: [
        { key: "kg-lite:128", value: "128", state: "available", exists: true, obtainable: true, needVip: false, freeListen: true },
        { key: "kg-lite:320", value: "320", state: "locked", exists: true, obtainable: false, needVip: true, freeListen: false, rawStatus: 0, failProcess: 12 },
        { key: "kg-lite:flac", value: "flac", state: "missing", exists: false, obtainable: false, needVip: false, freeListen: false },
        { key: "kg-lite:high", value: "high", state: "unknown", exists: true, obtainable: false, needVip: false, freeListen: false },
      ],
    }, false);

    expect(mapped.fallbackUnknown).toBe(false);
    const byKey = new Map(mapped.options.map((o) => [o.key, o]));
    expect(byKey.get("kg-lite:128")).toMatchObject({ enabled: true, badge: undefined, kgLiteState: "available" });
    expect(byKey.get("kg-lite:320")).toMatchObject({ enabled: true, badge: undefined, loginRequired: false, kgLiteState: "locked" });
    expect(byKey.has("kg-lite:flac")).toBe(false);
    expect(byKey.get("kg-lite:high")).toMatchObject({ enabled: true, badge: "状态未知", kgLiteState: "unknown" });
    expect(byKey.get("kg-lite:viper_atmos")).toMatchObject({ enabled: true, badge: "状态未知", kgLiteState: "unknown" });

    const failed = applyKgLiteQualityStates(vipOptions, null, true);
    expect(failed.fallbackUnknown).toBe(true);
    expect(failed.options.every((o) => o.enabled && o.badge === "状态未知" && o.kgLiteState === "unknown")).toBe(true);
  });

  it("caches on-demand qualities per endpoint/auth/song and supports envelope/raw payloads", async () => {
    mockState.requestMusicReadonlyProxy.mockResolvedValue({
      payload: {
        success: true,
        code: 0,
        data: {
          songId: SAMPLE_HASH,
          qualities: [
            { key: "kg-lite:128", value: "128", state: "available", exists: true, obtainable: true, needVip: false, freeListen: true },
          ],
        },
      },
      headers: new Headers(),
    });

    const first = await fetchKgLiteSongQualities({ hash: SAMPLE_HASH, albumId: "960327", albumAudioId: "32069214" });
    const second = await fetchKgLiteSongQualities({ hash: SAMPLE_HASH, albumId: "960327", albumAudioId: "32069214" });
    expect(first).toEqual(second);
    expect(mockState.requestMusicReadonlyProxy).toHaveBeenCalledTimes(1);
    expect(mockState.requestMusicReadonlyProxy).toHaveBeenCalledWith("/kg-lite/song/qualities", {
      query: { hash: SAMPLE_HASH, album_id: "960327", album_audio_id: "32069214" },
    });

    mockState.bootstrap = makeBootstrap({ serviceBaseUrl: `${KG_LITE_BASE_2}/` });
    await fetchKgLiteSongQualities({ hash: SAMPLE_HASH, albumId: "960327", albumAudioId: "32069214" });
    expect(mockState.requestMusicReadonlyProxy).toHaveBeenCalledTimes(2);

    const direct = parseKgLiteQualitiesResponse({
      songId: SAMPLE_HASH,
      qualities: [{ key: "kg-lite:128", value: "128", state: "locked", exists: true, obtainable: false, needVip: true, freeListen: false }],
    });
    expect(direct.qualities[0]?.state).toBe("locked");
  });
});

describe("kg-lite single-POST playback and media URL extraction", () => {
  it("builds single-POST body and consumes x-pm-playback-quality without local multi-tier loop", async () => {
    const mediaUrl = mkUrl("http", "media.local.test", "/demo.mp3");
    expect(buildKgLitePlaybackRequestBody({
      id: SAMPLE_HASH,
      allowFallback: false,
      durationMs: 223_000,
      extra: { album_id: "960327", album_audio_id: "32069214" },
    })).toEqual({
      id: SAMPLE_HASH,
      allowFallback: true,
      durationMs: 223_000,
      extra: { album_id: "960327", album_audio_id: "32069214" },
    });

    expect(buildKgLitePlaybackRequestBody({
      id: SAMPLE_HASH,
      quality: "320",
      allowFallback: false,
    })).toEqual({
      id: SAMPLE_HASH,
      quality: "320",
      allowFallback: false,
    });

    mockState.requestPlaybackLinkPost.mockImplementation(async (_route: string, _body: unknown, onQuality?: (k: string) => void) => {
      onQuality?.("kg-lite:128");
      return { status: 1, priv_status: 1, url: [mediaUrl] };
    });

    const onQuality = vi.fn();
    const url = await resolveKgLitePlaybackUrl({
      id: SAMPLE_HASH,
      quality: "320",
      allowFallback: true,
      durationMs: 223_000,
      extra: { album_id: "960327", album_audio_id: "32069214" },
      onQuality,
    });

    expect(mockState.requestPlaybackLinkPost).toHaveBeenCalledTimes(1);
    expect(mockState.requestPlaybackLinkPost.mock.calls[0]?.[0]).toBe("/kg-lite/song/url");
    expect(onQuality).toHaveBeenCalledWith("kg-lite:128");
    expect(url).toBe(mediaUrl);
  });

  it("rejects status=2/3 and buy/pkg fail_process payloads", () => {
    const blockedUrl = mkUrl("http", "a.local.test", "/x.mp3");
    const okUrl = mkUrl("https", "cdn.local.test", "/ok.flac");
    expect(extractKgLiteMediaUrl({ status: 2, priv_status: 0, fail_process: ["pkg", "buy"], url: [blockedUrl] })).toBe("");
    expect(extractKgLiteMediaUrl({ status: 3, priv_status: 0, url: [blockedUrl] })).toBe("");
    expect(extractKgLiteMediaUrl({ status: 1, priv_status: 1, backupUrl: [okUrl] })).toBe(okUrl);
  });
});

describe("kg-lite media cache key isolation", () => {
  it("isolates cache keys across kg vs kg-lite, endpoint revisions, and effective quality tiers", () => {
    const kgKey = createMediaCacheKey({ source: "kg", id: SAMPLE_HASH, qualityKey: "kg:128" });
    const kgLite128 = createMediaCacheKey({ source: "kg-lite", id: SAMPLE_HASH, qualityKey: "kg-lite:128" });
    const kgLite320 = createMediaCacheKey({ source: "kg-lite", id: SAMPLE_HASH, qualityKey: "kg-lite:320" });

    expect(kgLite128).not.toBe(kgKey);
    expect(kgLite128).not.toBe(kgLite320);

    mockState.bootstrap = makeBootstrap({ serviceBaseUrl: `${KG_LITE_BASE_2}/` });
    const kgLiteOtherEndpoint = createMediaCacheKey({ source: "kg-lite", id: SAMPLE_HASH, qualityKey: "kg-lite:128" });
    expect(kgLiteOtherEndpoint).not.toBe(kgLite128);
  });
});
