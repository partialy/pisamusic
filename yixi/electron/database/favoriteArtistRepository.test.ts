import { DatabaseSync } from "node:sqlite";
import { describe, expect, it } from "vitest";
import { AppDatabase } from "./appDatabase";
import { migrateFavoriteArtists } from "./favoriteArtistsSchema";
import { migrateDatabase } from "./schema";

const IMG_BASE = "https" + "://cdn.invalid";

describe("favorite_artists Schema v12 & account isolation", () => {
  it("runs Schema v12 migration idempotently and never writes to sync_outbox", () => {
    const db = new DatabaseSync(":memory:");
    migrateDatabase(db);
    migrateFavoriteArtists(db);
    migrateDatabase(db);

    const migration = db
      .prepare("SELECT version, name FROM schema_migrations WHERE version = 12")
      .get() as { version: number; name: string } | undefined;
    expect(migration?.version).toBe(12);

    const columns = db
      .prepare("PRAGMA table_info(favorite_artists)")
      .all() as Array<{ name: string }>;
    expect(columns.map((c) => c.name)).toEqual([
      "account_id",
      "source",
      "artist_id",
      "name",
      "avatar_url",
      "created_at",
      "updated_at",
    ]);
    db.close();
  });

  it("isolates favorite artists across guest and signed-in accounts without touching sync_outbox", () => {
    const appDb = new AppDatabase(":memory:");
    const guest = appDb.favoriteArtists("");
    const userA = appDb.favoriteArtists("user-a");
    const userB = appDb.favoriteArtists("user-b");

    guest.add(
      { source: "kg", id: "3520", name: "周杰伦", avatarUrl: `${IMG_BASE}/kg.jpg` },
      1000,
    );
    userA.add(
      { source: "kg", id: "3520", name: "周杰伦", avatarUrl: `${IMG_BASE}/kg.jpg` },
      2000,
    );
    userA.add(
      { source: "qq", id: "0025NhlN2yWrP4", name: "周杰伦", avatarUrl: `${IMG_BASE}/qq.jpg` },
      3000,
    );
    userB.add(
      { source: "wy", id: "6452", name: "周杰伦", avatarUrl: `${IMG_BASE}/wy.jpg` },
      4000,
    );

    expect(guest.list().map((item) => `${item.source}:${item.artistId}`)).toEqual(["kg:3520"]);
    expect(userA.list().map((item) => `${item.source}:${item.artistId}`)).toEqual([
      "qq:0025NhlN2yWrP4",
      "kg:3520",
    ]);
    expect(userB.list().map((item) => `${item.source}:${item.artistId}`)).toEqual(["wy:6452"]);

    const updated = userA.add({ source: "kg", id: "3520", name: "周杰伦(Jay)" }, 5000);
    expect(updated.createdAt).toBe(2000);
    expect(updated.updatedAt).toBe(5000);
    expect(updated.avatarUrl).toBe(`${IMG_BASE}/kg.jpg`);
    expect(userA.list()[0].artistId).toBe("3520");

    const toggledOff = userA.toggle({ source: "kg", id: "3520", name: "周杰伦" });
    expect(toggledOff).toEqual({ collected: false, item: null });
    expect(userA.contains("kg", "3520")).toBe(false);
    expect(guest.contains("kg", "3520")).toBe(true);

    expect(() =>
      userA.add({ source: "soda" as "kg", id: "123", name: "非法音源" }),
    ).toThrow();
    expect(() =>
      userA.add({ source: "qq", id: "4558", name: "纯数字QQ非MID" }),
    ).toThrow();

    expect(
      appDb.accountLibrary({ accountId: "", deviceIdentity: "d" }).listSyncOutbox(),
    ).toHaveLength(0);
    expect(
      appDb.accountLibrary({ accountId: "user-a", deviceIdentity: "d" }).listSyncOutbox(),
    ).toHaveLength(0);
    expect(
      appDb.accountLibrary({ accountId: "user-b", deviceIdentity: "d" }).listSyncOutbox(),
    ).toHaveLength(0);

    appDb.close();
  });
});
