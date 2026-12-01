import { test } from "node:test";
import assert from "node:assert/strict";
import { openSqliteClient } from "./core/sqliteClient";
import { SONG_PLAYBACK_SQL } from "./schema/songPlaybackSchema";
import { SongPlaybackStore } from "./songPlaybackStore";

test("游客取链并发预占、释放、扣次及设备隔离", async () => {
  const db = openSqliteClient(":memory:");
  try {
    // DDL 逐条执行，避免依赖实际业务库。
    for (const sql of SONG_PLAYBACK_SQL.split(";").filter(value => value.trim())) await db.execute(sql);
    const store = new SongPlaybackStore(db);
    const device = { kind: "android" as const, deviceId: "device-1" };
    const results = await Promise.all(Array.from({ length: 20 }, () => store.reserve(device, 5)));
    const reservations = results.flatMap(result => result.reservation ? [result.reservation] : []);
    assert.equal(reservations.length, 5);
    await store.release(reservations[0]!);
    const retry = await store.reserve(device, 5);
    assert.ok(retry.reservation);
    await Promise.all([...reservations.slice(1), retry.reservation].map(reservation => store.commit(reservation)));
    assert.equal(await store.commit(retry.reservation), false);
    const exhausted = await store.reserve(device, 5);
    assert.equal(exhausted.used, 5);
    assert.equal(exhausted.reservation, null);
    const increased = await store.reserve(device, 6);
    assert.ok(increased.reservation);
    await db.execute("UPDATE song_playback_reservations SET expires_at=0 WHERE request_id=?", [increased.reservation.requestId]);
    assert.equal(await store.commit(increased.reservation), false);
    assert.ok((await store.reserve(device, 6)).reservation);
    assert.ok((await store.reserve({ kind: "desktop", deviceId: device.deviceId }, 5)).reservation);
    assert.equal((await store.reserve({ kind: "android", deviceId: "device-2" }, 0)).reservation, null);
  } finally { await db.close(); }
});
