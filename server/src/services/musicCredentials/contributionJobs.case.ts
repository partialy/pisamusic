import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { initializeDatabase, initSchema } from "../../db/appDb";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { contributionRewardCutoff, readUnsettledContributions } from "../../db/musicContributionRewardStore";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import {
  beijingDay, contributionDefaults, contributionPatrolAt, DAY_MS, dayAt, nextContributionPatrolAt,
  validateContributionPolicy, writeContributionPolicy, yesterdayBeijingDay,
} from "../../db/system/credentialContributionPolicyStore";
import {
  CONTRIBUTION_CHECK_TASK, CONTRIBUTION_REWARD_TASK, contributionCheckHandler, ensureContributionTasks, syncContributionTaskSchedule,
} from "./contributionJobs";
import type { ContributionCheck } from "./contributionValidation";
import { encryptCredential } from "./secret";
import { credentialCipherContext } from "../../db/musicContributionStore";

function makeTempDb(prefix: string) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  process.env.PISA_APP_DB_PATH = path.join(root, "test.db");
  process.env.MUSIC_CREDENTIALS_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
  return root;
}

async function seedContributorAccount(db: Awaited<ReturnType<typeof initializeDatabase>>, userId: string, credId: string, now: number) {
  await db.execute(
    "INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
    [userId, `${userId}@example.invalid`, userId, "hash", "", "default", now, now],
  );
  await db.execute(
    "INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [credId, "kg", credId, encryptCredential("token=ok;userid=1001", credentialCipherContext("kg", credId)), 1, "healthy", 0, 1, 0, 0, 0, now - DAY_MS, now - DAY_MS, userId, "fp-" + credId],
  );
  await db.execute(
    "INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [credId, userId, "kg", "approved", "auto", "passed", null, now, now - DAY_MS, 0, 0, null, now - DAY_MS],
  );
  await db.execute(
    "INSERT INTO music_contributors(user_id,became_at,account_count,active_account_count,total_downloads_earned,updated_at) VALUES(?,?,?,?,?,?)",
    [userId, now - DAY_MS, 1, 1, 0, now - DAY_MS],
  );
}

test("contribution policy validates dailyMin <= dailyCap and ignores legacy fields", () => {
  const parsed = validateContributionPolicy({
    ...contributionDefaults,
    settlementHour: 4,
    recheckDays: 1,
    maxUnknownChecks: 3,
    dailyMin: 2,
    dailyCap: 5,
  });
  assert.equal(parsed.dailyMin, 2);
  assert.equal(parsed.dailyCap, 5);
  assert.throws(() => validateContributionPolicy({
    ...contributionDefaults,
    dailyMin: 6,
    dailyCap: 5,
  }), /保底/);
});

test("巡检和奖励共享当天随机时间，零点窗口不跨日", () => {
  const start = dayAt("2026-12-14", 0);
  const slot = contributionPatrolAt("2026-12-14", 4);
  assert.ok(slot >= start + 3.5 * 3600_000 && slot <= start + 4.5 * 3600_000);
  assert.equal(nextContributionPatrolAt(start, 4), slot);
  assert.equal(nextContributionPatrolAt(start, 4, "2026-12-14"), contributionPatrolAt("2026-12-15", 4));
  assert.equal(contributionRewardCutoff(slot - 1, 4), "2026-12-13");
  assert.equal(contributionRewardCutoff(slot, 4), "2026-12-14");
  const midnightSlot = contributionPatrolAt("2026-12-14", 0);
  assert.ok(midnightSlot >= start && midnightSlot <= start + 30 * 60_000);
});

test("patrol sleeps until next daily run, settles min/cap reward, and handles unknown 10m retry", async () => {
  makeTempDb("pisa-contrib-jobs-");
  const db = await initializeDatabase();
  const now = Date.now();
  await seedContributorAccount(db, "u-pass", "c-pass", now);
  await seedContributorAccount(db, "u-unk", "c-unk", now);
  await seedContributorAccount(db, "u-exp", "c-exp", now);

  // c-pass 昨日有效调用 0 次，启用保底 3 次，应发 3 次
  const policy = {
    ...contributionDefaults,
    recheckEnabled: true,
    rewardsEnabled: true,
    recheckHour: 4,
    retryMinutes: 10,
    dailyMin: 3,
    dailyCap: 10,
  };
  await db.transaction(async tx => {
    await writeContributionPolicy(tx, policy, now);
  });
  await ensureContributionTasks(db);

  // 旧结算任务应被停用；巡检任务间隔为 1 天
  const checkTask = await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK);
  assert.ok(checkTask);
  assert.equal(Number(checkTask.interval_ms), DAY_MS);
  const rewardTask = await new ScheduledTaskStore(db).read(CONTRIBUTION_REWARD_TASK);
  assert.equal(rewardTask, null);

  // 模拟保存策略：不应将 next_run_at 设为 now
  await db.transaction(tx => syncContributionTaskSchedule(tx, policy, now));
  const afterSync = await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK);
  assert.equal(afterSync?.next_run_at, nextContributionPatrolAt(now, 4));

  // 第一轮：c-pass 通过，c-unk 首次 unknown，c-exp 直接 expired
  let mode: "first" | "retry-pass" | "retry-still-unknown" = "first";
  const validator = async (_source: string, _cookie: string): Promise<ContributionCheck> => {
    throw new Error("should not call");
  };
  void validator;
  const mockCheck = async (_source: string, cookie: string): Promise<ContributionCheck> => {
    if (cookie.includes("c-pass")) return { status: "passed", detail: { httpStatus: 200 } };
    if (cookie.includes("c-exp")) return { status: "expired", reason: "登录已过期", detail: { httpStatus: 401 } };
    if (mode === "first") return { status: "unknown", reason: "上游超时", detail: { httpStatus: 504 } };
    if (mode === "retry-pass") return { status: "passed", detail: { httpStatus: 200 } };
    return { status: "unknown", reason: "二次校验仍超时", detail: { httpStatus: 504 } };
  };

  // 按 credential_id 区分 cookie，便于 mock
  for (const id of ["c-pass", "c-unk", "c-exp"]) {
    await db.execute(
      "UPDATE music_source_credentials SET cookie_encrypted=? WHERE id=?",
      [encryptCredential(`token=${id};userid=${id}`, credentialCipherContext("kg", id)), id],
    );
  }

  const handler = contributionCheckHandler(db, async (source, cookie) => mockCheck(source, cookie), {
    staggerWindowMs: 0,
    check20028: async () => ({ status: "passed", reason: "ok", attempts: [] }),
  });
  const taskRow = (await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK))!;
  const res1 = await handler(taskRow, new AbortController().signal);
  await db.transaction(async tx => {
    if (res1.commit) await res1.commit(tx);
  });

  // 1) c-pass 已发昨日保底 3 次
  const yDay = yesterdayBeijingDay(Date.now());
  const passReward = await db.queryOne<{ status: string; amount: number }>(
    "SELECT status,amount FROM music_credential_reward_logs WHERE credential_id=? AND day_key=?",
    ["c-pass", yDay],
  );
  assert.equal(passReward?.status, "granted");
  assert.equal(passReward?.amount, 3);

  // 2) c-exp 已直接禁用并通知
  const expCred = await db.queryOne<{ enabled: number }>("SELECT enabled FROM music_source_credentials WHERE id='c-exp'");
  assert.equal(Number(expCred?.enabled), 0);
  const expMsg = await db.queryOne<{ content: string }>("SELECT content FROM direct_messages WHERE user_id='u-exp'");
  assert.ok(expMsg?.content.includes("禁用"));

  // 3) c-unk 保持启用，任务切到同一条复试时间。
  const unkCred1 = await db.queryOne<{ enabled: number; next_check_at: number }>(
    "SELECT m.enabled,c.next_check_at FROM music_source_credentials m JOIN music_credential_contributions c ON c.credential_id=m.id WHERE m.id='c-unk'",
  );
  assert.equal(Number(unkCred1?.enabled), 1);
  const taskAfter1 = (await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK))!;
  assert.equal(JSON.parse(taskAfter1.config_json).mode, "retry");
  assert.equal(taskAfter1.next_run_at, unkCred1?.next_check_at);

  // 模拟 10 分钟到期后，第二轮复试仍 unknown -> 应禁用并写明原因在日志中，且切回次日巡检
  await db.execute("UPDATE music_credential_contributions SET next_check_at=? WHERE credential_id='c-unk'", [Date.now() - 1000]);
  mode = "retry-still-unknown";
  const res2 = await handler(taskAfter1, new AbortController().signal);
  await db.transaction(async tx => {
    if (res2.commit) await res2.commit(tx);
  });

  const unkCred2 = await db.queryOne<{ enabled: number }>("SELECT enabled FROM music_source_credentials WHERE id='c-unk'");
  assert.equal(Number(unkCred2?.enabled), 0);
  const unkLog = await db.queryOne<{ result: string; reason: string; detail_json: string }>(
    "SELECT result,reason,detail_json FROM music_credential_validation_logs WHERE credential_id='c-unk' ORDER BY created_at DESC LIMIT 1",
  );
  assert.equal(unkLog?.result, "unknown");
  assert.ok(unkLog?.reason.includes("复试仍无法确认"));
  assert.ok(unkLog?.reason.includes("自动禁用"));
  assert.equal(JSON.parse(unkLog!.detail_json).finalAction, "disabled_after_retry");

  const unkMsg = await db.queryOne<{ content: string }>("SELECT content FROM direct_messages WHERE user_id='u-unk'");
  assert.ok(unkMsg?.content.includes("复试校验仍无法确认"));

  // 复试后切回下一次每日巡检。
  const taskAfter2 = (await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK))!;
  assert.equal(JSON.parse(taskAfter2.config_json).mode, "patrol");
  assert.equal(taskAfter2.next_run_at, nextContributionPatrolAt(Date.now(), 4, beijingDay(now)));
});

test("daily patrol pays outstanding usage even when the credential is disabled or expires during patrol", async () => {
  const realNow = Date.now;
  const originalKey = process.env.MUSIC_CREDENTIALS_KEY;
  const now = contributionPatrolAt("2026-12-14", 4);
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  Date.now = () => now;
  process.env.MUSIC_CREDENTIALS_KEY = "a".repeat(64);
  try {
    initSchema(raw);
    const yesterday = yesterdayBeijingDay(now);
    const older = beijingDay(now - 2 * DAY_MS);
    const today = beijingDay(now);
    const policy = { ...contributionDefaults, recheckEnabled: true, rewardsEnabled: true, dailyMin: 3, dailyCap: 6 };
    await db.transaction(tx => writeContributionPolicy(tx, policy, now - 4 * DAY_MS));

    const store = new MusicCredentialStore(db);
    for (const credential of ["disabled", "expires", "history", "no-usage"]) {
      await seedContributorAccount(db, "user-" + credential, credential, now);
      if (credential !== "expires") {
        assert.equal(await store.updateAccount(credential, 1, { name: credential, enabled: false, priority: 0 }), true);
      }
    }
    for (const [credential, day, count] of [
      ["disabled", yesterday, 40], ["expires", yesterday, 50], ["history", older, 100], ["disabled", today, 70],
    ] as const) {
      await db.execute(
        "INSERT INTO music_credential_daily_stats (credential_id,day_key,user_id,source,rewardable_count,updated_at) VALUES(?,?,?,?,?,?)",
        [credential, day, "user-" + credential, "kg", count, now - 60_000],
      );
    }
    const dayOfFailedReward = beijingDay(now - 3 * DAY_MS);
    await db.execute(
      `INSERT INTO music_credential_reward_logs
       (credential_id,day_key,user_id,source,eligible_count,ratio_bps,amount,status,error_code,created_at,updated_at)
       VALUES(?,?,?,?,0,1000,3,'failed','QUOTA_ADJUST_FAILED',?,?)`,
      ["disabled", dayOfFailedReward, "user-disabled", "kg", now - DAY_MS, now - DAY_MS],
    );
    const firstPage = await readUnsettledContributions(db, today, now, 2);
    const secondPage = await readUnsettledContributions(db, today, now, 2, firstPage[1]);
    assert.deepEqual(firstPage.map(row => row.day_key), [dayOfFailedReward, older]);
    assert.deepEqual(secondPage.map(row => row.credential_id), ["disabled", "expires"]);
    const tasks = new ScheduledTaskStore(db);
    Date.now = () => now - 60_000;
    await tasks.create({
      id: CONTRIBUTION_CHECK_TASK, type: "CREDENTIAL_VIP_CHECK", name: "旧定点巡检", config: { mode: "patrol" },
      scheduleType: "fixed", intervalMs: DAY_MS, enabled: true, nextRunAt: dayAt(today, 4),
    });
    await ensureContributionTasks(db);
    await db.transaction(tx => syncContributionTaskSchedule(tx, policy));
    assert.equal((await tasks.read(CONTRIBUTION_CHECK_TASK))?.next_run_at, now);
    assert.equal(await tasks.claim(), null);
    Date.now = () => now;
    const task = await tasks.claim();
    assert.ok(task);
    assert.equal(task.id, CONTRIBUTION_CHECK_TASK);
    let checks = 0;
    const handler = contributionCheckHandler(db, async () => {
      checks++;
      return { status: "expired", reason: "登录已过期" };
    });
    const result = await handler(task, new AbortController().signal);
    assert.equal(await tasks.finish(task, result), true);
    assert.equal((await tasks.read(CONTRIBUTION_CHECK_TASK))?.next_run_at, contributionPatrolAt("2026-12-15", 4));
    assert.equal(result.detail.disabled, 1);
    assert.equal(result.detail.rewarded, 4);
    assert.equal(result.detail.granted, 18);
    assert.equal(result.detail.rewardFailures, 0);
    assert.equal(checks, 1);
    assert.equal(Number((await store.read("expires"))?.enabled), 0);
    const rewards = await db.query<{ credential_id: string; day_key: string; amount: number; status: string }>(
      "SELECT credential_id,day_key,amount,status FROM music_credential_reward_logs ORDER BY day_key,credential_id",
    );
    assert.deepEqual(rewards.map(row => [row.credential_id, row.day_key, Number(row.amount), row.status]), [
      ["disabled", dayOfFailedReward, 3, "granted"], ["history", older, 6, "granted"],
      ["disabled", yesterday, 4, "granted"], ["expires", yesterday, 5, "granted"],
    ]);
    const again = await handler(task, new AbortController().signal);
    assert.equal(again.detail.rewarded, 0);
    const ledger = await db.queryOne<{ count: number }>(
      "SELECT COUNT(*) count FROM song_download_extra_logs WHERE source_type='credential_contribution'",
    );
    assert.equal(Number(ledger?.count), 4);
  } finally {
    Date.now = realNow;
    if (originalKey === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = originalKey;
    await db.close();
  }
});
