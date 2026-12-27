import { describe, expect, it, vi } from "vitest";
import { mkdtempSync, rmSync, writeFileSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
vi.mock("../core/appPaths", () => ({ getDatabasePath: () => ":memory:" }));
import { PublicRequestCache, cacheExpiry } from "./cacheManager";
import { configureNativePersonalAccounts } from "../music/native/personalAccounts";
import { projectPublicGatewayPayload, isPublicKgPlaylist, isPublicWyPlaylist, verifiesWyPublicPage, projectWyTrackPage } from "./publicGatewayPayload";

const valid = (rows: string[]) => rows.length > 0;

describe("public request cache", () => {
  it("keeps public cache hits across personal account login and switching", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    const loader = vi.fn(async () => ["public song"]);
    let uid: string | null = null;
    configureNativePersonalAccounts(source => source === "kg" && uid
      ? { source, userId: uid, cookie: "synthetic", revision: uid } : null);
    try {
      await cache.load("songSearch", "kg", ["keyword"], valid, loader);
      await cache.load("songSearch", "wy", ["keyword"], valid, loader);
      uid = "101";
      expect(await cache.load("songSearch", "kg", ["keyword"], valid, loader)).toEqual(["public song"]);
      expect(await cache.load("songSearch", "wy", ["keyword"], valid, loader)).toEqual(["public song"]);
      uid = "102";
      await cache.load("songSearch", "kg", ["keyword"], valid, loader);
      await cache.load("songSearch", "wy", ["keyword"], valid, loader);
      uid = null;
      await cache.load("songSearch", "kg", ["keyword"], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
    } finally { configureNativePersonalAccounts(() => null); cache.close(); }
  });
  it("persists across instance restarts and isolates page/source", async () => {
    const dir = mkdtempSync(join(tmpdir(), "pm-request-cache-"));
    const filename = () => join(dir, "cache.db");
    let cache = new PublicRequestCache(filename);
    const loader = vi.fn(async () => ["song"]);
    try {
      expect(await cache.load("songSearch", "kg", ["test", 1], valid, loader)).toEqual(["song"]);
      await cache.load("songSearch", "kg", ["test", 1], valid, loader);
      expect(loader).toHaveBeenCalledTimes(1);
      cache.close();
      cache = new PublicRequestCache(filename);
      await cache.load("songSearch", "kg", ["test", 1], valid, loader);
      expect(loader).toHaveBeenCalledTimes(1);
      await cache.load("songSearch", "kg", ["test", 2], valid, loader);
      await cache.load("songSearch", "wy", ["test", 1], valid, loader);
      expect(loader).toHaveBeenCalledTimes(3);
    } finally { cache.close(); rmSync(dir, { recursive: true, force: true }); }
  });
  it("coalesces identical concurrent requests and excludes errors and empty values", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    try {
      const loader = vi.fn(async () => ["song"]);
      await Promise.all(Array.from({ length: 10 }, () => cache.load("songSearch", "kg", [1], valid, loader)));
      expect(loader).toHaveBeenCalledTimes(1);
      const empty = vi.fn(async () => []);
      await cache.load("songSearch", "kg", [2], valid, empty);
      await cache.load("songSearch", "kg", [2], valid, empty);
      expect(empty).toHaveBeenCalledTimes(2);
      const fail = vi.fn(async () => { throw Error("upstream"); });
      await expect(cache.load("songSearch", "kg", [3], valid, fail)).rejects.toThrow("upstream");
      await expect(cache.load("songSearch", "kg", [3], valid, fail)).rejects.toThrow("upstream");
      expect(fail).toHaveBeenCalledTimes(2);
    } finally { cache.close(); }
  });
  it("expires daily entries at Shanghai midnight", async () => {
    let now = Date.parse("2026-12-07T15:59:59Z");
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    const loader = vi.fn(async () => ["song"]);
    try {
      expect(cacheExpiry("daily", now)).toBe(Date.parse("2026-12-07T16:00:00Z"));
      await cache.load("daily", "kg", [], valid, loader);
      await cache.load("daily", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(1);
      now += 1000;
      await cache.load("daily", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
    } finally { cache.close(); }
  });
  it("persists only projected public daily fields, while leaving the live response intact", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    const original = { status: 1, error_code: 0, data: {
      mid: "private", sign: "secret", song_list: [{ hash: "song", songname: "Song", token: "secret", singerinfo: [{ name: "Singer", token: "secret" }] }],
    } };
    const loader = vi.fn(async () => original);
    try {
      const isValid = (value: typeof original) => value.data.song_list.length > 0;
      const project = (value: typeof original) => projectPublicGatewayPayload(value, "kg", "daily") as typeof original;
      expect(await cache.load("daily", "kg", [], isValid, loader, project)).toEqual(original);
      const cached = await cache.load("daily", "kg", [], isValid, loader, project);
      expect(JSON.stringify(cached)).not.toMatch(/private|secret|token/);
      expect(cached.data.song_list[0].hash).toBe("song");
      expect(loader).toHaveBeenCalledTimes(1);
    } finally { cache.close(); }
  });
  it("applies changed TTL without invalidating other entries and respects epoch and disable", async () => {
    let now = 100000;
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    const loader = vi.fn(async () => ["song"]);
    try {
      await cache.load("songSearch", "kg", [], valid, loader);
      now += 2000;
      cache.configure({ ttlSec: { songSearch: 1 } });
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
      cache.configure({ ttlSec: { songSearch: 100 } });
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
      cache.configure({ epoch: 2 });
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(3);
      cache.configure({ epoch: 2, enabled: false });
      await cache.load("songSearch", "kg", [], valid, loader);
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(5);
    } finally { cache.close(); }
  });
  it("clear and local disable prevent an older request writing back", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    let finish!: (rows: string[]) => void;
    const old = cache.load("songSearch", "kg", [], valid, () => new Promise(resolve => { finish = resolve; }));
    try {
      await Promise.resolve();
      cache.clearAll();
      finish(["old"]);
      await old;
      expect(cache.status().entries).toBe(0);
      const loader = vi.fn(async () => ["new"]);
      await cache.load("songSearch", "kg", [], valid, loader);
      cache.setEnabled(false);
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
      cache.setEnabled(true);
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
    } finally { cache.close(); }
  });
  it("requires positive KG public proof and never coalesces unverified playlist responses", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    const publicRow = { global_collection_id: "id", is_pri: 0, is_publish: 1, is_drop: 0 };
    expect(isPublicKgPlaylist(publicRow, "id")).toBe(true);
    expect(isPublicKgPlaylist({ ...publicRow, is_pri: 1 }, "id")).toBe(false);
    expect(isPublicKgPlaylist({ ...publicRow, is_pri: undefined }, "id")).toBe(false);
    expect(isPublicKgPlaylist(publicRow, "other")).toBe(false);
    try {
      const loader = vi.fn(async () => ({ ...publicRow, is_pri: 1 }));
      const validate = (value: typeof publicRow) => isPublicKgPlaylist(value, "id");
      await Promise.all([cache.load("playlistDetail", "kg", ["id"], validate, loader, v => v, false),
        cache.load("playlistDetail", "kg", ["id"], validate, loader, v => v, false)]);
      expect(loader).toHaveBeenCalledTimes(2);
      expect(cache.status().entries).toBe(0);
    } finally { cache.close(); }
  });
  it("uses bounded stale data only for transient faults, never for daily or private-sensitive routes", async () => {
    let now = 100000;
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    cache.configure({ ttlSec: { songSearch: 1, playlistTracks: 1 } });
    const fail = async (): Promise<string[]> => { throw Object.assign(new Error("unavailable"), { status: 503 }); };
    try {
      await cache.load("songSearch", "kg", [], valid, async () => ["cached"]);
      await cache.load("playlistTracks", "kg", [], valid, async () => ["tracks"]);
      await cache.load("daily", "kg", [], valid, async () => ["daily"]);
      now += 2000;
      expect(await cache.load("songSearch", "kg", [], valid, fail)).toEqual(["cached"]);
      expect(cache.status().staleHits).toBe(1);
      await expect(cache.load("songSearch", "kg", [], valid, async () => { throw Object.assign(new Error("forbidden"), { status: 403 }); })).rejects.toThrow("forbidden");
      await expect(cache.load("playlistTracks", "kg", [], valid, fail)).rejects.toThrow("unavailable");
      now += 86400000;
      await expect(cache.load("daily", "kg", [], valid, fail)).rejects.toThrow("unavailable");
      cache.configure({ ttlSec: { songSearch: 1 }, staleOnError: false });
      await expect(cache.load("songSearch", "kg", [], valid, fail)).rejects.toThrow("unavailable");
      cache.configure({ ttlSec: { songSearch: 1 } });
      now += 7 * 86400000;
      await expect(cache.load("songSearch", "kg", [], valid, fail)).rejects.toThrow("unavailable");
    } finally { cache.close(); }
  });
  it("can clear a category independently, and explicitly bypass fresh non-daily entries", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    const loader = vi.fn(async () => ["song"]);
    try {
      await cache.load("songSearch", "kg", [], valid, loader);
      await cache.load("categories", "kg", [], valid, loader);
      cache.clear("songSearch");
      await cache.load("categories", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(2);
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(3);
      await cache.load("songSearch", "kg", [], valid, loader, v => v, true, true);
      expect(loader).toHaveBeenCalledTimes(4);
      await cache.load("daily", "kg", [], valid, loader);
      await cache.load("daily", "kg", [], valid, loader, v => v, true, true);
      expect(loader).toHaveBeenCalledTimes(5);
    } finally { cache.close(); }
  });
  it("persists cumulative counters across process-like instances", async () => {
    const dir = mkdtempSync(join(tmpdir(), "request-cache-counters-"));
    const filename = () => join(dir, "cache.db");
    let cache = new PublicRequestCache(filename);
    try {
      await cache.load("songSearch", "kg", [], valid, async () => ["song"]);
      await cache.load("songSearch", "kg", [], valid, async () => ["song"]);
      expect(cache.status().hits).toBe(1);
      cache.close();
      cache = new PublicRequestCache(filename);
      expect(cache.status().hits).toBe(1);
      expect(cache.status().misses).toBe(1);
    } finally { cache.close(); rmSync(dir, { recursive: true, force: true }); }
  });
  it("honors per-source TTL overrides and the fixed daily boundary", async () => {
    let now = 100000;
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    cache.configure({ ttlSec: { songSearch: 100 }, sourceTtlSec: { "kg.songSearch": 1, "qq.songSearch": 0, "wy.daily": 0 } });
    const loader = vi.fn(async () => ["song"]);
    try {
      await cache.load("songSearch", "online|kg|endpoint", [], valid, loader);
      await cache.load("songSearch", "wy|endpoint", [], valid, loader);
      now += 2000;
      await cache.load("songSearch", "online|kg|endpoint", [], valid, loader);
      await cache.load("songSearch", "wy|endpoint", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(3);
      await cache.load("songSearch", "music-service|qq|endpoint", [], valid, loader);
      await cache.load("songSearch", "music-service|qq|endpoint", [], valid, loader);
      await cache.load("daily", "wy|endpoint", [], valid, loader);
      await cache.load("daily", "wy|endpoint", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(7);
    } finally { cache.close(); }
  });
  it("requires public WY identity, no cloud tracks, authoritative count and exact page ordering", () => {
    const playlist = { id: 15, privacy: 0, cloudTrackCount: 0, trackCount: 3, trackIds: [{id: 1}, {id: 2}, {id: 3}] };
    const detail = { code: 200, playlist };
    const page = { code: 200, songs: [{id: 2, name: "song", cookie: "private"}, {id: 3}] };
    expect(isPublicWyPlaylist(playlist, "15")).toBe(true);
    expect(verifiesWyPublicPage(detail, page, "15", 1, 2)).toBe(true);
    expect(verifiesWyPublicPage(detail, page, "15", 0, 2)).toBe(false);
    expect(verifiesWyPublicPage({ ...detail, playlist: { ...playlist, privacy: 10 } }, page, "15", 1, 2)).toBe(false);
    expect(verifiesWyPublicPage({ ...detail, playlist: { ...playlist, cloudTrackCount: 1 } }, page, "15", 1, 2)).toBe(false);
    expect(verifiesWyPublicPage({ ...detail, playlist: { ...playlist, trackCount: 4 } }, page, "15", 1, 2)).toBe(false);
    expect(verifiesWyPublicPage({ ...detail, playlist: { ...playlist, cloudTrackCount: undefined } }, page, "15", 1, 2)).toBe(false);
    expect(JSON.stringify(projectWyTrackPage(page))).not.toContain("private");
  });
  it("recovers a corrupt disposable database without touching other files", async () => {
    const dir = mkdtempSync(join(tmpdir(), "request-cache-corruption-"));
    const filename = () => join(dir, "request_cache.db");
    writeFileSync(filename(), "not a sqlite database".repeat(100));
    const sibling = join(dir, "account.db");
    writeFileSync(sibling, "must survive");
    const cache = new PublicRequestCache(filename);
    const loader = vi.fn(async () => ["fresh"]);
    try {
      await cache.load("songSearch", "kg", [], valid, loader);
      await cache.load("songSearch", "kg", [], valid, loader);
      expect(loader).toHaveBeenCalledTimes(1);
      expect(cache.status().entries).toBe(1);
      expect(statSync(sibling).size).toBe(12);
    } finally { cache.close(); rmSync(dir, { recursive: true, force: true }); }
  });
  it("reclaims physical database pages after clearing a category", async () => {
    const dir = mkdtempSync(join(tmpdir(), "request-cache-vacuum-"));
    const cache = new PublicRequestCache(() => join(dir, "request_cache.db"));
    try {
      for (let i = 0; i < 8; i++) await cache.load("songSearch", "kg", [i], valid, async () => ["x".repeat(250000)]);
      await cache.load("categories", "kg", [], valid, async () => ["keep"]);
      const before = cache.status().bytes;
      cache.clear("songSearch");
      expect(cache.status().entries).toBe(1);
      expect(cache.status().bytes).toBeLessThan(before / 2);
      expect(await cache.load("categories", "kg", [], valid, async () => ["wrong"])).toEqual(["keep"]);
    } finally { cache.close(); rmSync(dir, { recursive: true, force: true }); }
  });
  it("caches only explicit zero-result proof for at most two minutes and never as stale data", async () => {
    let now = 100000;
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    type Result = { code: number; count?: number; rows?: string[] };
    const positive = (value: Result) => value.code === 200 && !!value.rows?.length;
    const negative = (value: Result) => value.code === 200 && value.count === 0 && Array.isArray(value.rows) && value.rows.length === 0;
    const loader = vi.fn(async (): Promise<Result> => ({code: 200, count: 0, rows: []}));
    const load = (key: string, fn: () => Promise<Result>) => cache.load("songSearch", "wy", [key], positive, fn, v => v, true, false, negative);
    try {
      await load("empty", loader);
      now += 119999;
      await load("empty", loader);
      expect(loader).toHaveBeenCalledTimes(1);
      now++;
      await expect(load("empty", async () => { throw Object.assign(new Error("offline"), {status: 503}); })).rejects.toThrow("offline");
      await load("empty", loader);
      expect(loader).toHaveBeenCalledTimes(2);
      const invalid = vi.fn(async (): Promise<Result> => ({code: 200, rows: []}));
      await load("unknown", invalid);
      await load("unknown", invalid);
      expect(invalid).toHaveBeenCalledTimes(2);
      const denied = vi.fn(async (): Promise<Result> => ({code: 403, count: 0, rows: []}));
      await load("denied", denied);
      await load("denied", denied);
      expect(denied).toHaveBeenCalledTimes(2);
    } finally { cache.close(); }
  });
  it("a forced playlist refresh does not join or get overwritten by an older in-flight request", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    let resolveOld!: (value: string[]) => void;
    try {
      const old = cache.load("playlistTracks", "kg", ["list"], valid, () => new Promise(resolve => { resolveOld = resolve; }));
      await Promise.resolve();
      expect(await cache.load("playlistTracks", "kg", ["list"], valid, async () => ["fresh"], v => v, true, true)).toEqual(["fresh"]);
      resolveOld(["old"]);
      await old;
      const unexpected = vi.fn(async () => ["unexpected"]);
      expect(await cache.load("playlistTracks", "kg", ["list"], valid, unexpected)).toEqual(["fresh"]);
      expect(unexpected).not.toHaveBeenCalled();
      await cache.load("playlistTracks", "kg", ["list"], valid, async () => [], v => v, false, true);
      expect(await cache.load("playlistTracks", "kg", ["list"], valid, unexpected)).toEqual(["unexpected"]);
      expect(unexpected).toHaveBeenCalledTimes(1);
    } finally { cache.close(); }
  });
  it("emits stale notice only after a successful bounded fallback", async () => {
    let now = 100000;
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    const notice = vi.fn();
    cache.onStaleHit = notice;
    cache.configure({ttlSec: {songSearch: 1}});
    try {
      await cache.load("songSearch", "kg", [], valid, async () => ["cached"]);
      now += 1000;
      await cache.load("songSearch", "kg", [], valid, async () => { throw Object.assign(new Error("offline"), {status: 503}); });
      expect(notice).toHaveBeenCalledExactlyOnceWith("songSearch");
      await expect(cache.load("songSearch", "kg", [], valid, async () => { throw Object.assign(new Error("denied"), {status: 403}); })).rejects.toThrow("denied");
      expect(notice).toHaveBeenCalledTimes(1);
    } finally { cache.close(); }
  });
  it("does not join a previous day's still-running request", async () => {
    let now = Date.parse("2026-12-07T15:59:59Z");
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    let resolveOld!: (rows: string[]) => void;
    const old = cache.load("daily", "kg", [], valid, () => new Promise(resolve => { resolveOld = resolve; }));
    try {
      await Promise.resolve();
      now += 1000;
      expect(await cache.load("daily", "kg", [], valid, async () => ["today"])).toEqual(["today"]);
      resolveOld(["yesterday"]);
      expect(await old).toEqual(["yesterday"]);
      expect(await cache.load("daily", "kg", [], valid, async () => ["unexpected"])).toEqual(["today"]);
    } finally { cache.close(); }
  });
  it("resolves TTL priority as sourceTtlSec > ttlSec(>=0) > tierTtlSec > default and supports artist-v4", async () => {
    let now = 100_000;
    const cache = new PublicRequestCache(() => ":memory:", () => now);
    cache.configure({
      tierTtlSec: { semiStatic: 10 },
      ttlSec: { songSearch: -1, playlistSearch: 5 },
      sourceTtlSec: { "kg.songSearch": 2 },
    });
    const loader = vi.fn(async () => ["song"]);
    try {
      await cache.load("songSearch", "artist-v4|KG|https://host|direct", ["a"], valid, loader);
      await cache.load("songSearch", "wy|https://host", ["b"], valid, loader);
      await cache.load("playlistSearch", "wy|https://host", ["c"], valid, loader);
      now += 3000;
      await cache.load("songSearch", "artist-v4|KG|https://host|direct", ["a"], valid, loader);
      await cache.load("songSearch", "wy|https://host", ["b"], valid, loader);
      await cache.load("playlistSearch", "wy|https://host", ["c"], valid, loader);
      expect(loader).toHaveBeenCalledTimes(4);
      now += 3000;
      await cache.load("songSearch", "wy|https://host", ["b"], valid, loader);
      await cache.load("playlistSearch", "wy|https://host", ["c"], valid, loader);
      expect(loader).toHaveBeenCalledTimes(5);
      now += 5000;
      await cache.load("songSearch", "wy|https://host", ["b"], valid, loader);
      expect(loader).toHaveBeenCalledTimes(6);
    } finally { cache.close(); }
  });
  it("warms up only preloadable hot entries and cleans expired entries during maintenance", async () => {
    const dir = mkdtempSync(join(tmpdir(), "request-cache-warmup-"));
    const filename = () => join(dir, "request_cache.db");
    let now = 100_000;
    let cache = new PublicRequestCache(filename, () => now);
    try {
      await cache.load("hotSearch", "kg", ["hot"], valid, async () => ["hot-data"]);
      await cache.load("songSearch", "kg", ["cold"], valid, async () => ["cold-data"]);
      await cache.load("comments", "kg", ["c1"], valid, async () => ["comment-data"]);
      cache.close();

      cache = new PublicRequestCache(filename, () => now);
      expect(cache.warmupHotEntries()).toBe(1);

      // 推进时间使 comments 过期（volatile staleMs = 5m）
      now += 6 * 60_000;
      cache.runMaintenance(true);
      expect(cache.status().entries).toBe(2);
    } finally { cache.close(); rmSync(dir, { recursive: true, force: true }); }
  });
});
