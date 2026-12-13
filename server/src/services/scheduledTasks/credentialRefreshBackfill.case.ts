import assert from "node:assert/strict";
import { test } from "node:test";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { MUSIC_CREDENTIAL_SQL } from "../../db/schema/musicCredentialSchema";
import { SCHEDULED_TASK_SQL } from "../../db/schema/scheduledTaskSchema";
import { boundRefreshTask, createBoundRefreshTask } from "../musicCredentials/credentialRefreshSchedule";
import type { CredentialDiagnosticResult } from "../musicCredentials/diagnosticTypes";
import type { RefreshableCredentialSource } from "../musicCredentials/pool";
import { createMissingCredentialRefreshTasks, parseRefreshSchedule } from "./taskService";

test("批量补建跨页验证并跳过现有任务、失效账号和检查期间停用的账号", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "a".repeat(64);
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    const store = new MusicCredentialStore(db);
    const kg = await store.create({ source: "kg", name: "酷狗", cookie: "userid=1; token=valid" });
    const wy = await store.create({ source: "wy", name: "网易云", cookie: "MUSIC_U=valid" });
    const qq = await store.create({ source: "qq", name: "QQ", cookie: "musicid=1; musickey=valid" });
    const expired = await store.create({ source: "kg", name: "已过期", cookie: "userid=2; token=expired" });
    const offline = await store.create({ source: "wy", name: "网络异常", cookie: "MUSIC_U=offline" });
    const disabled = await store.create({ source: "kg", name: "已停用", cookie: "userid=3; token=skip", enabled: false });
    const racing = await store.create({ source: "wy", name: "检查中停用", cookie: "MUSIC_U=racing" });
    const existing = await store.create({ source: "kg", name: "已有任务", cookie: "userid=4; token=skip" });
    const existingAccount = (await store.read(existing))!;
    const custom = await db.transaction(tx => createBoundRefreshTask(tx, existingAccount, "",
      { schedule: { schedule_type: "fixed", interval_ms: 86400000, min_interval_ms: null, max_interval_ms: null } }));

    const inspect = async (_source: RefreshableCredentialSource, cookie: string): Promise<CredentialDiagnosticResult["status"]> => {
      assert.ok(!cookie.endsWith("=skip"));
      if (cookie.endsWith("=expired")) return "expired";
      if (cookie.endsWith("=offline")) return "unavailable";
      if (cookie.endsWith("=racing")) await db.execute("UPDATE music_source_credentials SET enabled=0 WHERE id=?", [racing]);
      return "valid";
    };
    const first = await createMissingCredentialRefreshTasks(db, "", inspect);
    assert.ok(first.nextCursor);
    const last = await createMissingCredentialRefreshTasks(db, first.nextCursor, inspect);
    assert.equal(last.nextCursor, null);
    assert.equal(first.created + last.created, 3);
    assert.equal(first.invalid + last.invalid, 1);
    assert.equal(first.unavailable + last.unavailable, 1);
    assert.equal(first.skipped + last.skipped, 1);
    for (const [id, minHours, maxHours] of [[kg, 20 * 24, 26 * 24], [wy, 30 * 24, 170 * 24], [qq, 40, 70]] as const) {
      const task = await boundRefreshTask(db, id);
      assert.equal(task?.schedule_type, "random");
      assert.equal(task.min_interval_ms, minHours * 3600000);
      assert.equal(task.max_interval_ms, maxHours * 3600000);
      assert.ok(task.next_run_at! >= task.created_at + task.min_interval_ms!);
      assert.ok(task.next_run_at! <= task.created_at + task.max_interval_ms!);
    }
    for (const id of [expired, offline, disabled, racing]) assert.equal(await boundRefreshTask(db, id), null);
    const preserved = await boundRefreshTask(db, existing);
    assert.equal(preserved?.id, custom.id);
    assert.equal(preserved.interval_ms, 86400000);
    assert.equal((await createMissingCredentialRefreshTasks(db, "", inspect)).created, 0);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("固定和随机周期均支持 180 天，拒绝越界及反向随机区间", () => {
  const day = 86400000;
  for (const duration of [25 * day, 175 * day, 180 * day]) {
    assert.equal(parseRefreshSchedule({ scheduleType: "fixed", intervalMs: duration }).interval_ms, duration);
  }
  assert.equal(parseRefreshSchedule({ scheduleType: "random", minIntervalMs: 30 * day, maxIntervalMs: 180 * day }).max_interval_ms, 180 * day);
  assert.throws(() => parseRefreshSchedule({ scheduleType: "fixed", intervalMs: 180 * day + 1 }));
  assert.throws(() => parseRefreshSchedule({ scheduleType: "random", minIntervalMs: 30 * day, maxIntervalMs: 181 * day }));
  assert.throws(() => parseRefreshSchedule({ scheduleType: "random", minIntervalMs: 30 * day, maxIntervalMs: 25 * day }));
});
