import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { initializeDatabase } from "../../db/appDb";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import {
  beijingDay, contributionDefaults, DAY_MS, validateContributionPolicy, writeContributionPolicy, yesterdayBeijingDay,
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
  assert.ok(afterSync && Number(afterSync.next_run_at) > now + 60_000);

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

  const handler = contributionCheckHandler(db, async (source, cookie) => mockCheck(source, cookie));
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

  // 3) c-unk 保持启用但进入 10 分钟复试，nextDelayMs 约 10 分钟且任务 config.mode === 'retry'
  const unkCred1 = await db.queryOne<{ enabled: number }>("SELECT enabled FROM music_source_credentials WHERE id='c-unk'");
  assert.equal(Number(unkCred1?.enabled), 1);
  assert.ok(res1.nextDelayMs && res1.nextDelayMs <= 10 * 60_000 + 2000 && res1.nextDelayMs >= 9 * 60_000);
  const taskAfter1 = (await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK))!;
  assert.equal(JSON.parse(taskAfter1.config_json).mode, "retry");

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

  // 切回次日定点巡检，nextDelayMs 应大于 10 分钟（直至明日 4:00），不再每 5 分钟空跑
  const taskAfter2 = (await new ScheduledTaskStore(db).read(CONTRIBUTION_CHECK_TASK))!;
  assert.equal(JSON.parse(taskAfter2.config_json).mode, "patrol");
  assert.ok(res2.nextDelayMs && res2.nextDelayMs > 15 * 60_000);
  assert.equal(beijingDay(Date.now() + res2.nextDelayMs) >= beijingDay(Date.now()), true);
});
