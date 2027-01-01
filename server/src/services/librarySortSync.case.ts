import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { test } from "node:test";
import { SqliteClient } from "../db/core/sqliteClient";
import { SQLITE_BASELINE_SQL } from "../db/schema/sqlite/baseline";
import { applySyncChanges, listSyncChanges, SyncValidationError } from "./syncService";

const phone = { userId: "u", deviceId: "phone" };
const desktop = { ...phone, deviceId: "desktop" };
const sort = (opId: string, payload: unknown, itemKey = "favorites") => ({
  opId, itemType: "library_sort", itemKey, payload, action: "upsert", clientUpdatedAt: "100",
});

function setup() {
  const raw = new DatabaseSync(":memory:");
  raw.exec(SQLITE_BASELINE_SQL);
  raw.exec(`INSERT INTO users(id,email,username,password_hash,display_name,avatar_key,created_at,updated_at)
    VALUES('u','sort@example.test','sort','','排序','',1,1)`);
  const db = new SqliteClient(raw);
  const push = (...changes: unknown[]) => applySyncChanges(phone, changes, db);
  const pull = (since = 0, librarySort = 1) => listSyncChanges(desktop, { since, librarySort, protocol: 2 }, db);
  return { db, push, pull };
}

test("双端排序保留手动历史、按列表裁决冲突，旧客户端游标能结束", async t => {
  const { db, push, pull } = setup();
  t.after(() => db.close());
  const orderedKeys = ["wy:3", "kg:1", "bilibili:BV1|123"];
  const first = await push(sort("a", { mode: "manual", orderedKeys }));
  const second = await applySyncChanges(desktop, [{
    ...sort("b", { mode: "artist_desc" }), baseVersion: first.version, clientUpdatedAt: "200",
  }], db);
  assert.equal((await push({ ...sort("c", { mode: "default" }), baseVersion: first.version })).conflicts, 1);
  assert.deepEqual((await pull(first.version)).changes[0].payload, { mode: "artist_desc", orderedKeys });
  assert.deepEqual((await pull(0, 0)).changes, []);
  const legacy = await pull(first.version, 0);
  assert.equal(legacy.version, first.version);
  assert.equal(legacy.changes.length, 0);
  await push({ ...sort("d", {}, "wy:3"), itemType: "favorite_song", action: "delete" });
  const delta = await pull(second.version);
  assert.deepEqual(delta.changes.at(-1)?.payload, { mode: "artist_desc", orderedKeys: orderedKeys.slice(1) });
  assert.equal((await pull(first.version, 0)).changes.length, 1);
});

test("分块按设备隔离，缺块不发布，重传与最终提交幂等", async t => {
  const { db, push, pull } = setup();
  t.after(() => db.close());
  const part = (index: number) => ({ ...sort("op", { index, orderedKeys: ["qq:" + index] }), itemType: "library_sort_part" });
  const end = sort("op", { mode: "manual", partCount: 2 });
  await push(part(1));
  await push(part(1));
  await applySyncChanges(desktop, [part(0)], db);
  await assert.rejects(push(end), SyncValidationError);
  assert.deepEqual((await pull()).changes, []);
  await push(part(0));
  assert.equal((await push(end)).version, 1);
  assert.equal((await push(end)).accepted, 0);
  assert.deepEqual((await pull()).changes[0].payload, { mode: "manual", orderedKeys: ["qq:0", "qq:1"] });
});

test("本机文件与私有字段不得入云，父歌单删除派生排序墓碑并阻止迟到写入", async t => {
  const { db, push, pull } = setup();
  t.after(() => db.close());
  const scope = "local:p";
  const uuid = "12345678-1234-1234-1234-123456789012";
  const local = "local:" + uuid + ":" + uuid;
  const manual = { mode: "manual", orderedKeys: [local] };
  await assert.rejects(push(sort("a", manual)), SyncValidationError);
  for (const payload of [{ mode: "none" }, { mode: "default", path: "x" },
    ...[["local:file:///private"], ["kg:1", "kg:1"], ["wy:https://x"]].map(orderedKeys => ({mode: "manual", orderedKeys}))])
    await assert.rejects(push(sort("x", payload, scope)), SyncValidationError);
  const parent = { ...sort("p", { id: "p", source: "local" }, scope), itemType: "user_playlist" };
  const start = await push(parent, sort("b", manual, scope));
  const deleted = await push({ ...parent, opId: "del", action: "delete" });
  assert.equal(deleted.accepted, 1);
  assert.deepEqual((await pull(start.version)).changes.map(c => c.action), ["delete", "delete"]);
  assert.equal((await push(sort("late", manual, scope))).rejectedItems[0].reason, "parent_deleted");
});


test("自建歌单 local:ID 删除原始 ID 曲目并拒绝迟到写入", async t => {
  const { db, push, pull } = setup();
  t.after(() => db.close());
  const parent = { opId: "parent", itemType: "user_playlist", itemKey: "local:p", action: "upsert", payload: { id: "p", source: "local", name: "测试" }, clientUpdatedAt: "100" };
  const track = { opId: "track", itemType: "playlist_track", itemKey: "p|wy:1", action: "upsert", payload: { source: "wy", id: "1", name: "测试" }, clientUpdatedAt: "101" };
  const start = await push(parent, track);
  const removed = await push({ ...parent, opId: "delete-parent", action: "delete", clientUpdatedAt: "102" });
  assert.equal(removed.accepted, 1);
  assert.deepEqual((await pull(start.version)).changes.map(change => [change.itemType, change.itemKey, change.action]), [
    ["user_playlist", "local:p", "delete"], ["playlist_track", "p|wy:1", "delete"],
  ]);
  const late = await push({ ...track, opId: "late-track", clientUpdatedAt: "103" });
  assert.equal(late.rejectedItems[0].reason, "parent_deleted");
});
