import { describe, expect, it } from "vitest";
import { DatabaseSync } from "node:sqlite";
import { migrateThirdPartyFavorites } from "../database/thirdPartyFavoritesSchema";
import { computeDiff, mapDtoToSong, REFRESH_INTERVAL_MS, shouldAutoRefresh } from "./mapper";
import { ThirdPartyFavoriteStore } from "./store";

function createTestDb() {
  const db = new DatabaseSync(":memory:");
  db.exec(`
    CREATE TABLE IF NOT EXISTS schema_migrations (
      version INTEGER PRIMARY KEY,
      name TEXT NOT NULL,
      applied_at TEXT NOT NULL
    );
  `);
  migrateThirdPartyFavorites(db);
  return db;
}

describe("thirdPartyFav mapper & store", () => {
  it("normalizes KG title/artist and extracts album_audio_id", () => {
    const song = mapDtoToSong("kg", {
      id: "HASH_01",
      name: "周杰伦 - 晴天.mp3",
      singer: "",
      album: "叶惠美",
      cover: "//img.example/cover.jpg",
      duration: 269000,
      playback: { album_audio_id: "123456789" },
    });
    expect(song).not.toBeNull();
    expect(song?.name).toBe("晴天");
    expect(song?.singer).toBe("周杰伦");
    expect(song?.cover).toBe("https://img.example/cover.jpg");
    expect(song?.kgMixSongId).toBe("123456789");
    expect(song?.duration).toBe(269000);
  });

  it("maps QQ playback extra and falls back to album_mid cover", () => {
    const song = mapDtoToSong("qq", {
      id: "001ABCdefGHI",
      name: "七里香",
      singer: "周杰伦",
      album: "七里香",
      cover: "",
      duration: 299000,
      playback: { mid: "001ABCdefGHI", album_mid: "003RMaRI1iFoYd", song_id: 102065756 },
    });
    expect(song?.urlParam).toBe("001ABCdefGHI");
    expect(song?.musicServiceExtra?.songmid).toBe("001ABCdefGHI");
    expect(song?.musicServiceExtra?.album_mid).toBe("003RMaRI1iFoYd");
    expect(song?.cover).toContain("003RMaRI1iFoYd.jpg");
  });

  it("checks 24h auto-refresh threshold", () => {
    const now = 1_800_000_000_000;
    expect(shouldAutoRefresh(0, now)).toBe(true);
    expect(shouldAutoRefresh(now - REFRESH_INTERVAL_MS + 1000, now)).toBe(false);
    expect(shouldAutoRefresh(now - REFRESH_INTERVAL_MS, now)).toBe(true);
  });

  it("computes incremental diff and persists in SQLite while clearing old scopes", () => {
    const db = createTestDb();
    const store = new ThirdPartyFavoriteStore(db);

    const s1 = mapDtoToSong("wy", { id: "1", name: "Song A", singer: "Artist A", duration: 180000 })!;
    const s2 = mapDtoToSong("wy", { id: "2", name: "Song B", singer: "Artist B", duration: 200000 })!;
    const s3 = mapDtoToSong("wy", { id: "3", name: "Song C", singer: "Artist C", duration: 210000 })!;

    const r1 = store.applyIncrementalUpdate({
      cacheScope: "wy:acc1",
      source: "wy",
      accountId: "acc1",
      newSongs: [s1, s2],
      refreshedAt: 1000,
    });
    expect(r1).toMatchObject({ addedCount: 2, removedCount: 0, updatedCount: 0, totalCount: 2, changed: true });

    const r2 = store.applyIncrementalUpdate({
      cacheScope: "wy:acc1",
      source: "wy",
      accountId: "acc1",
      newSongs: [s1, s3],
      refreshedAt: 2000,
    });
    expect(r2).toMatchObject({ addedCount: 1, removedCount: 1, updatedCount: 0, totalCount: 2, changed: true });

    const snap = store.readSnapshot("wy:acc1", "wy");
    expect(snap.songs.map((x) => x.id)).toEqual(["1", "3"]);
    expect(snap.lastRefreshedAt).toBe(2000);

    // 切换账号写入新 scope，旧 scope 应被自动清理
    store.applyIncrementalUpdate({
      cacheScope: "wy:acc2",
      source: "wy",
      accountId: "acc2",
      newSongs: [s2],
      refreshedAt: 3000,
    });
    expect(store.readSnapshot("wy:acc1", "wy").songs).toHaveLength(0);
    expect(store.readSnapshot("wy:acc2", "wy").songs.map((x) => x.id)).toEqual(["2"]);

    // computeDiff 幂等检查
    const noop = computeDiff([s2], [s2]);
    expect(noop.changed).toBe(false);
    db.close();
  });
});
