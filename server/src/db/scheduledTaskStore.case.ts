import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "./core/sqliteClient";
import { SCHEDULED_TASK_SQL } from "./schema/scheduledTaskSchema";
import { ScheduledTaskStore, TASK_LEASE_MS } from "./scheduledTaskStore";

test("定时任务租约、过期恢复、旧执行 fencing 和暂停恢复", async () => {
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(SCHEDULED_TASK_SQL); raw.exec(SCHEDULED_TASK_SQL);
    const store = new ScheduledTaskStore(db), now = Date.now();
    await store.create({ id: "a", type: "COOKIE_REFRESH", name: "测试", config: {}, resourceKey: "credential:1", scheduleType: "fixed", intervalMs: 1000, enabled: true, nextRunAt: now });
    await assert.rejects(store.create({ id: "b", type: "COOKIE_REFRESH", name: "重复", config: {}, resourceKey: "credential:1", scheduleType: "fixed", intervalMs: 1000, enabled: true }));
    const a = (await store.claim(now))!;
    assert.equal(a.id, "a");
    assert.equal(await store.claim(now), null);
    const next = (await store.claim(now + TASK_LEASE_MS + 1))!;
    assert.notEqual(a.lease_owner, next.lease_owner);
    let wrote = false;
    assert.equal(await store.finish(a, { success: true, detail: {}, commit: async () => { wrote = true; } }, now + TASK_LEASE_MS + 2), false);
    assert.equal(wrote, false);
    assert.equal(await store.finish(next, { success: true, detail: {} }, now + TASK_LEASE_MS + 3), true);
    const waiting = (await store.read("a"))!;
    assert.equal(waiting.status, "waiting");
    assert.equal(await store.control("a", waiting.revision, "pause"), true);
    assert.equal(await store.claim(now + 100000), null);
    assert.equal(await store.control("a", waiting.revision + 1, "resume"), true);
    const running = (await store.claim(now + 100001))!;
    await store.release(running, now + 100002);
    assert.equal((await store.read("a"))?.status, "waiting");
    assert.equal((await store.runs("a", 0, 20)).total, 3);
  } finally { await db.close(); }
});
