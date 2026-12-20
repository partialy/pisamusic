import assert from "node:assert/strict";
import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import { initSchema } from "../../db/appDb";
import { SqliteClient } from "../../db/core/sqliteClient";
import { initializeSqliteSchemaMetadata } from "../../db/schema/runner";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { credentialCipherContext } from "../../db/musicContributionStore";
import { finishMusicLinkLog, getMusicLinkLog, insertMusicLinkLog, listMusicLinkLogs } from "../../db/musicLinkLogStore";
import { DEFAULT_KG_20028_TEST_HASH, parseKg20028TestHashes, writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { contributionDefaults, DAY_MS, writeContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { LinkOperationTrace, MusicLinkTrace } from "../musicLinks/trace";
import { fetchManagedMusicLink } from "./managedLink";
import { persistKgCredentialDevice } from "./kgCredentialDevice";
import { encryptCredential } from "./secret";
import {
  Appeal20028Error,
  Restore20028Error,
  appealCredential20028,
  disableCredentialFor20028,
  is20028Response,
  probeCredential20028Single,
  restoreCredentialFor20028,
  runCredential20028Check,
} from "./kg20028Service";
import { getClientNotificationDetail } from "../notificationService";
import { adminSoftDeleteUserNotification } from "../../db/notificationStore";
import { acquireActionExecutionLock, releaseActionExecutionLock } from "../notificationActionState";
import { CONTRIBUTION_CHECK_TASK, contributionCheckHandler, ensureContributionTasks, planStaggeredPatrolQueue } from "./contributionJobs";

const FAIL_20028_BODY = { fail_process: ["pkg"], errcode: 20028, status: 2 };
const OK_KG_BODY = { error_code: 0, status: 1, url: ["https://audio.example.test/full.mp3"] };

async function createFixture() {
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys=ON");
  const db = new SqliteClient(raw);
  initSchema(raw);
  await initializeSqliteSchemaMetadata(db);
  return db;
}

async function seedContributedKg(db: SqliteClient, userId: string, credId: string, now: number, source: "kg" | "kg-lite" = "kg") {
  await db.execute(
    "INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
    [userId, `${userId}@test.local`, userId, "hash", "", "default", now, now],
  );
  const cookie = `token=t-${credId}; userid=1001; dfid=df-${credId}`;
  await db.execute(
    "INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [credId, source, `投稿-${credId}`, encryptCredential(cookie, credentialCipherContext(source, credId)), 1, "healthy", 0, 1, 0, 0, 0, now - DAY_MS, now - DAY_MS, userId, `fp-${credId}`],
  );
  await db.execute(
    "INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [credId, userId, source, "approved", "auto", "passed", now + 30 * DAY_MS, now, now - DAY_MS, 0, 0, null, now - DAY_MS],
  );
  await db.execute(
    "INSERT INTO music_contributors(user_id,became_at,account_count,active_account_count,total_downloads_earned,updated_at) VALUES(?,?,?,?,?,?)",
    [userId, now - DAY_MS, 1, 1, 0, now - DAY_MS],
  );
  await persistKgCredentialDevice(db, credId, source, cookie, `df-${credId}`);
}

test("20028 响应识别与测试 Hash 配置解析", () => {
  assert.equal(is20028Response(FAIL_20028_BODY), true);
  assert.equal(is20028Response({ error_code: 20028 }), true);
  assert.equal(is20028Response({ data: { errcode: 20028 } }), true);
  assert.equal(is20028Response(OK_KG_BODY), false);
  assert.deepEqual(parseKg20028TestHashes(undefined), [DEFAULT_KG_20028_TEST_HASH]);
  assert.deepEqual(
    parseKg20028TestHashes("93c00897311a513d098463bbe68aa8ac, aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa，93C00897311A513D098463BBE68AA8AC"),
    ["93C00897311A513D098463BBE68AA8AC", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"],
  );
  assert.throws(() => parseKg20028TestHashes("not-a-valid-hash"));
});

test("双 Hash 判定、短暂禁用（仅新版通知）及投稿者申诉恢复流程", async () => {
  const db = await createFixture();
  const now = Date.now();
  try {
    await db.execute(
      "INSERT OR REPLACE INTO bootstrap_endpoints(key,value,sort_order) VALUES('kgBaseUrl','https://kg.example.test/',1)",
    );
    await db.execute(
      "INSERT OR REPLACE INTO app_settings(id,gateway_secret,gateway_as,created_at,updated_at) VALUES(1,'secret-test','as-test',?,?)",
      [now, now],
    );
    await writeCredentialSettings(db, {
      kgMode: "round-robin",
      kgLiteMode: "round-robin",
      wyMode: "round-robin",
      qqMode: "round-robin",
      miguMode: "round-robin",
      fivesingMode: "round-robin",
      qianqianMode: "round-robin",
      wyOs: "android",
      wyAppver: "9.6.22",
      kg20028TestHashes: `${DEFAULT_KG_20028_TEST_HASH},AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA`,
    });
    await seedContributedKg(db, "u-20028", "cred-20028", now, "kg");

    const store = new MusicCredentialStore(db);
    const adminId = await store.create({
      source: "kg",
      name: "自建KG",
      cookie: "token=t-admin; userid=2002; dfid=df-admin",
      enabled: true,
    });

    // 1) 单次探测：不污染凭据成功/失败次数，强制 128 音质与 bypassCache
    const seenUrls: string[] = [];
    const probe = await probeCredential20028Single(db, "cred-20028", DEFAULT_KG_20028_TEST_HASH, {
      fetcher: async (url, init) => {
        seenUrls.push(String(url));
        assert.equal(new Headers(init?.headers).get("x-apicache-bypass"), "1");
        assert.equal(new URL(String(url)).searchParams.get("quality"), "128");
        return Response.json(FAIL_20028_BODY);
      },
    });
    assert.equal(probe.is20028, true);
    assert.equal((await store.read("cred-20028"))?.request_count, 0);
    assert.equal((await store.read("cred-20028"))?.failure_count, 0);
    assert.equal(seenUrls.length, 1);

    // 2) 双 Hash 校验：第 1 个 20028，第 2 个正常 -> 判定通过
    let callIdx = 0;
    const mixed = await runCredential20028Check(db, "cred-20028", {
      fetcher: async () => Response.json(++callIdx === 1 ? FAIL_20028_BODY : OK_KG_BODY),
    });
    assert.equal(mixed.status, "passed");
    assert.equal(mixed.attempts.length, 2);

    // 3) 连续两次 20028 -> error_20028
    const confirmed = await runCredential20028Check(db, "cred-20028", {
      fetcher: async () => Response.json(FAIL_20028_BODY),
    });
    assert.equal(confirmed.status, "error_20028");
    assert.equal(confirmed.attempts.length, 2);

    // 4) 投稿凭据禁用并通知：仅发新版 user_notifications，不写 direct_messages，且幂等
    const d1 = await disableCredentialFor20028(db, "cred-20028", { trigger: "admin_20028", actor: "admin" });
    assert.equal(d1.disabled, true);
    assert.equal(d1.notified, true);
    const d2 = await disableCredentialFor20028(db, "cred-20028", { trigger: "admin_20028", actor: "admin" });
    assert.equal(d2.alreadyDisabled, true);
    assert.equal(d2.notified, false);

    const dmCount = await db.queryOne<{ c: number }>("SELECT COUNT(*) c FROM direct_messages WHERE user_id='u-20028'");
    assert.equal(Number(dmCount?.c), 0);
    const notif = await db.queryOne<{ template_code: string; summary: string }>(
      "SELECT template_code, summary FROM user_notifications WHERE user_id='u-20028'",
    );
    assert.equal(notif?.template_code, "firefly_credential_20028");
    assert.ok(notif?.summary.includes("请求发生了错误，请重新登录。"));

    // 自建凭据禁用不发通知
    const adminDisable = await disableCredentialFor20028(db, adminId, { trigger: "scheduled" });
    assert.equal(adminDisable.disabled, true);
    assert.equal(adminDisable.notified, false);

    // 5) 投稿者申诉：仍返回 20028 -> 保持禁用并返回指定提示
    const appealFail = await appealCredential20028("u-20028", "cred-20028", {
      db,
      fetcher: async () => Response.json(FAIL_20028_BODY),
    });
    assert.equal(appealFail.passed, false);
    assert.equal(appealFail.enabled, false);
    assert.equal(appealFail.message, "验证失败，请稍等一两分钟再试，或者撤回后重新登录");
    assert.equal(Number((await store.read("cred-20028"))?.enabled), 0);

    // 清除冷却时间后再次申诉，返回正常 -> 自动恢复启用
    await db.execute("DELETE FROM music_credential_validation_logs WHERE trigger_type='appeal_20028'");
    const appealPass = await appealCredential20028("u-20028", "cred-20028", {
      db,
      fetcher: async () => Response.json(OK_KG_BODY),
    });
    assert.equal(appealPass.passed, true);
    assert.equal(appealPass.enabled, true);
    assert.equal(Number((await store.read("cred-20028"))?.enabled), 1);
    assert.equal((await store.read("cred-20028"))?.last_error, null);
  } finally {
    await db.close();
  }
});

test("号池取链遇 20028 自动切换凭据、异步禁用通知，且取链日志记录完整凭据链路与缓存 no", async () => {
  const db = await createFixture();
  const now = Date.now();
  try {
    await seedContributedKg(db, "u-c1", "cred-1", now, "kg");
    await seedContributedKg(db, "u-c2", "cred-2", now, "kg");
    await db.execute("UPDATE music_source_credentials SET priority=1 WHERE id='cred-1'");
    await db.execute("UPDATE music_source_credentials SET priority=2 WHERE id='cred-2'");
    await writeCredentialSettings(db, {
      kgMode: "priority",
      kgLiteMode: "priority",
      wyMode: "round-robin",
      qqMode: "round-robin",
      miguMode: "round-robin",
      fivesingMode: "round-robin",
      qianqianMode: "round-robin",
      wyOs: "android",
      wyAppver: "9.6.22",
      kg20028TestHashes: DEFAULT_KG_20028_TEST_HASH,
    });

    const op = new LinkOperationTrace();
    const reply = await fetchManagedMusicLink(
      db,
      "kg",
      new URL("https://kg.example.test/song/url?hash=93c00897311a513d098463bbe68aa8ac&quality=128"),
      { secret: "s", as: "a" },
      async (_url, init) => {
        const cookie = new Headers(init?.headers).get("cookie") ?? "";
        if (cookie.includes("t-cred-1")) return Response.json(FAIL_20028_BODY);
        return Response.json(OK_KG_BODY);
      },
      undefined,
      { method: "GET" },
      (ev) => {
        op.recordCredential(ev.credentialId);
        op.add("credential", ev);
      },
    );
    assert.equal(reply.credentialId, "cred-2");
    assert.equal(op.credentialSummary(), "cred-1,cred-2");

    // 等待异步后台禁用与通知完成
    await new Promise(resolve => setTimeout(resolve, 120));
    const store = new MusicCredentialStore(db);
    assert.equal(Number((await store.read("cred-1"))?.enabled), 0);
    assert.equal((await store.read("cred-1"))?.last_error, "error_20028");
    const notif = await db.queryOne<{ template_code: string }>(
      "SELECT template_code FROM user_notifications WHERE user_id='u-c1'",
    );
    assert.equal(notif?.template_code, "firefly_credential_20028");

    // 写入取链日志（回源多凭据链 + 缓存命中 no）并验证查询检索与名称回填
    const logOrigin = new MusicLinkTrace("kg", "play", "127.0.0.1");
    logOrigin.row.created_at = now;
    await insertMusicLinkLog(logOrigin.row, db);
    logOrigin.operation(op, "cache-key-1", false);
    logOrigin.row.status = "success";
    await finishMusicLinkLog(logOrigin.row, db);

    const logCache = new MusicLinkTrace("kg", "play", "127.0.0.1");
    logCache.row.created_at = now + 1;
    await insertMusicLinkLog(logCache.row, db);
    const cacheOp = new LinkOperationTrace();
    cacheOp.cacheHitNoCredential = true;
    logCache.operation(cacheOp, "cache-key-1", false);
    logCache.row.status = "success";
    await finishMusicLinkLog(logCache.row, db);

    const byFirst = await listMusicLinkLogs({ from: now - 1000, to: now + 5000, keyword: "cred-1" }, db);
    assert.equal(byFirst.total, 1);
    assert.equal(byFirst.list[0]?.credential_id, "cred-1,cred-2");
    assert.deepEqual(
      byFirst.list[0]?.credentials.map(c => `${c.id}:${c.name}`),
      ["cred-1:投稿-cred-1", "cred-2:投稿-cred-2"],
    );

    const cacheDetail = await getMusicLinkLog(logCache.id, db);
    assert.equal(cacheDetail?.credential_id, "no");
    assert.deepEqual(cacheDetail?.credentials, []);
  } finally {
    await db.close();
  }
});

test("每日巡检 1 小时错峰分片执行，并覆盖自建 KG 凭据 20028 禁用（不发通知）", async () => {
  const db = await createFixture();
  const now = Date.now();
  try {
    await seedContributedKg(db, "u-s1", "cred-s1", now, "kg");
    await seedContributedKg(db, "u-s2", "cred-s2", now, "kg");
    const store = new MusicCredentialStore(db);
    const adminKgId = await store.create({
      source: "kg",
      name: "自建巡检KG",
      cookie: "token=t-adm; userid=9001; dfid=df-adm",
      enabled: true,
    });
    const policy = { ...contributionDefaults, recheckEnabled: true, rewardsEnabled: false };
    await db.transaction(tx => writeContributionPolicy(tx, policy, now));
    await ensureContributionTasks(db);

    // 验证错峰队列均匀分布在 55 分钟内
    const queue = planStaggeredPatrolQueue(
      [
        { credentialId: "cred-s1", kind: "contribution" },
        { credentialId: "cred-s2", kind: "contribution" },
        { credentialId: adminKgId, kind: "admin" },
      ],
      "2026-12-19",
      now,
      55 * 60_000,
    );
    assert.equal(queue.length, 3);
    assert.equal(queue[0]?.runAt, now);
    assert.ok(queue[2]!.runAt > now && queue[2]!.runAt <= now + 55 * 60_000);

    // 模拟 3 次错峰步进执行：cred-s1 正常、cred-s2 命中 20028、adminKgId 命中 20028
    const handler = contributionCheckHandler(
      db,
      async () => ({ status: "passed" }),
      {
        staggerWindowMs: 55 * 60_000,
        check20028: async (_db, id) =>
          id === "cred-s1"
            ? { status: "passed", reason: "ok", attempts: [] }
            : { status: "error_20028", reason: "连续两次 20028", attempts: [] },
      },
    );

    const taskStore = new ScheduledTaskStore(db);
    for (let step = 0; step < 3; step++) {
      const taskRow = (await taskStore.read(CONTRIBUTION_CHECK_TASK))!;
      const res = await handler(taskRow, new AbortController().signal);
      await db.transaction(async tx => {
        if (res.commit) await res.commit(tx);
      });
      if (step < 2) {
        const nextRow = (await taskStore.read(CONTRIBUTION_CHECK_TASK))!;
        const nextCfg = JSON.parse(nextRow.config_json) as { mode: string; queue?: Array<{ runAt: number }> };
        assert.equal(nextCfg.mode, "patrol_step");
        assert.equal(nextCfg.queue?.length, 2 - step);
        // 模拟时间推进到队列下一个槽位
        nextCfg.queue![0]!.runAt = Date.now() - 1000;
        await db.execute("UPDATE scheduled_tasks SET config_json=?,next_run_at=? WHERE id=?", [
          JSON.stringify(nextCfg),
          Date.now() - 1000,
          CONTRIBUTION_CHECK_TASK,
        ]);
      }
    }

    assert.equal(Number((await store.read("cred-s1"))?.enabled), 1);
    assert.equal(Number((await store.read("cred-s2"))?.enabled), 0);
    assert.equal(Number((await store.read(adminKgId))?.enabled), 0);
    const s2Notif = await db.queryOne<{ c: number }>("SELECT COUNT(*) c FROM user_notifications WHERE user_id='u-s2' AND template_code='firefly_credential_20028'");
    assert.equal(Number(s2Notif?.c), 1);
    const totalNotif = await db.queryOne<{ c: number }>("SELECT COUNT(*) c FROM user_notifications");
    assert.equal(Number(totalNotif?.c), 1);
  } finally {
    await db.close();
  }
});

test("通用动作状态持久化、周期隔离、跨进程并发锁、安全校验与删除清理", async () => {
  const db = await createFixture();
  const now = Date.now();
  try {
    await db.execute(
      "INSERT OR REPLACE INTO bootstrap_endpoints(key,value,sort_order) VALUES('kgBaseUrl','https://kg.example.test/',1)",
    );
    await db.execute(
      "INSERT OR REPLACE INTO app_settings(id,gateway_secret,gateway_as,created_at,updated_at) VALUES(1,'secret-test','as-test',?,?)",
      [now, now],
    );
    await writeCredentialSettings(db, {
      kgMode: "round-robin",
      kgLiteMode: "round-robin",
      wyMode: "round-robin",
      qqMode: "round-robin",
      miguMode: "round-robin",
      fivesingMode: "round-robin",
      qianqianMode: "round-robin",
      wyOs: "android",
      wyAppver: "9.6.22",
      kg20028TestHashes: DEFAULT_KG_20028_TEST_HASH,
    });
    await seedContributedKg(db, "u-owner", "cred-cycle", now, "kg");
    await seedContributedKg(db, "u-other", "cred-other", now, "kg");

    // 1) 首次 20028 禁用并生成通知 n1
    const d1 = await disableCredentialFor20028(db, "cred-cycle", { trigger: "admin_20028", actor: "admin", now });
    assert.equal(d1.notified, true);
    const n1Row = await db.queryOne<{ id: string }>(
      "SELECT id FROM user_notifications WHERE user_id='u-owner' ORDER BY created_at DESC LIMIT 1",
    );
    const n1Id = n1Row!.id;
    const n1Uri = `pm://action/appeal_20028?credentialId=cred-cycle&notificationId=${n1Id}`;
    const detail1 = await getClientNotificationDetail("u-owner", n1Id, false, db);
    assert.equal(detail1.actionStates?.[n1Uri]?.status, "enabled");
    assert.equal(detail1.actionStates?.[n1Uri]?.executable, true);
    assert.equal(detail1.actionStates?.[n1Uri]?.label, "重新校验并启用");

    // 2) 安全校验：非本人凭据 / 非本人通知 / 伪造不匹配 notificationId 均拒绝
    await assert.rejects(
      appealCredential20028("u-other", "cred-cycle", { db, notificationId: n1Id }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 404,
    );
    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", { db, notificationId: "fake-notif-id" }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 404,
    );

    // 3) 跨进程执行锁防重 + 过期租约可自动恢复
    let upstreamCalls = 0;
    let releaseSlowFetch!: () => void;
    const slowFetch = new Promise<void>((resolve) => { releaseSlowFetch = resolve; });
    const p1 = appealCredential20028("u-owner", "cred-cycle", {
      db,
      notificationId: n1Id,
      fetcher: async () => {
        upstreamCalls += 1;
        await slowFetch;
        return Response.json(FAIL_20028_BODY);
      },
    });
    // 等待 p1 持锁并进入上游探测
    await new Promise((r) => setTimeout(r, 40));
    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", {
        db,
        notificationId: n1Id,
        fetcher: async () => {
          upstreamCalls += 1;
          return Response.json(OK_KG_BODY);
        },
      }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 429 && e.code === "ACTION_IN_PROGRESS",
    );
    releaseSlowFetch();
    const rFail = await p1;
    assert.equal(rFail.passed, false);
    assert.equal(upstreamCalls, 1);

    // 校验失败不得标记完成，且锁已释放
    const afterFail = await getClientNotificationDetail("u-owner", n1Id, false, db);
    assert.equal(afterFail.actionStates?.[n1Uri]?.status, "enabled");
    assert.equal(afterFail.actionStates?.[n1Uri]?.executable, true);

    // 验证超时锁可被新进程接管
    const staleOwner = await acquireActionExecutionLock(db, "appeal_20028:cred-cycle", 1_000, now - 10_000);
    assert.ok(staleOwner);
    const freshOwner = await acquireActionExecutionLock(db, "appeal_20028:cred-cycle", 30_000, now);
    assert.ok(freshOwner);
    await releaseActionExecutionLock(db, "appeal_20028:cred-cycle", freshOwner!);

    // 4) 校验期间凭据被管理员修改 revision 时拒绝恢复（状态冲突 409）
    await db.execute("DELETE FROM music_credential_validation_logs WHERE trigger_type='appeal_20028'");
    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", {
        db,
        notificationId: n1Id,
        fetcher: async () => {
          await db.execute("UPDATE music_source_credentials SET revision=revision+1 WHERE id='cred-cycle'");
          return Response.json(OK_KG_BODY);
        },
      }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 409 && e.code === "STATE_CONFLICT",
    );
    assert.equal(Number((await db.queryOne<{ enabled: number }>("SELECT enabled FROM music_source_credentials WHERE id='cred-cycle'"))?.enabled), 0);

    // 5) 申诉成功：原子恢复凭据并持久化完成态；清理校验日志后完成态不丢失；重复请求不调上游
    await db.execute("DELETE FROM music_credential_validation_logs WHERE trigger_type='appeal_20028'");
    upstreamCalls = 0;
    const rPass = await appealCredential20028("u-owner", "cred-cycle", {
      db,
      notificationId: n1Id,
      fetcher: async () => {
        upstreamCalls += 1;
        return Response.json(OK_KG_BODY);
      },
    });
    assert.equal(rPass.passed, true);
    assert.equal(rPass.actionState?.status, "completed");
    assert.equal(rPass.actionState?.executable, false);
    assert.equal(rPass.actionState?.label, "已启用");
    assert.equal(upstreamCalls, 1);

    await db.execute("DELETE FROM music_credential_validation_logs");
    const afterLogClean = await getClientNotificationDetail("u-owner", n1Id, false, db);
    assert.equal(afterLogClean.actionStates?.[n1Uri]?.status, "completed");
    assert.equal(afterLogClean.actionStates?.[n1Uri]?.executable, false);
    assert.equal(afterLogClean.actionStates?.[n1Uri]?.label, "已启用");

    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", {
        db,
        notificationId: n1Id,
        fetcher: async () => {
          upstreamCalls += 1;
          return Response.json(OK_KG_BODY);
        },
      }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 409 && e.code === "ACTION_ALREADY_COMPLETED",
    );
    assert.equal(upstreamCalls, 1);

    // 6) 同一凭据再次发生 20028 异常 -> 生成新通知 n2；旧通知 n1 保持已完成且不可用于恢复；新通知 n2 允许申诉
    const d2 = await disableCredentialFor20028(db, "cred-cycle", { trigger: "runtime_20028", now: now + 60_000 });
    assert.equal(d2.disabled, true);
    assert.equal(d2.notified, true);
    const n2Row = await db.queryOne<{ id: string }>(
      "SELECT id FROM user_notifications WHERE user_id='u-owner' AND id<>? ORDER BY created_at DESC LIMIT 1",
      [n1Id],
    );
    const n2Id = n2Row!.id;
    const n2Uri = `pm://action/appeal_20028?credentialId=cred-cycle&notificationId=${n2Id}`;
    const detail1Again = await getClientNotificationDetail("u-owner", n1Id, false, db);
    assert.equal(detail1Again.actionStates?.[n1Uri]?.status, "completed");
    const detail2 = await getClientNotificationDetail("u-owner", n2Id, false, db);
    assert.equal(detail2.actionStates?.[n2Uri]?.status, "enabled");
    assert.equal(detail2.actionStates?.[n2Uri]?.executable, true);

    // 旧通知不能用于恢复新一轮异常
    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", { db, notificationId: n1Id }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 409 && e.code === "ACTION_ALREADY_COMPLETED",
    );

    // 7) 管理员手动停用不可绕过
    await db.execute("UPDATE music_credential_contributions SET manual_disabled=1 WHERE credential_id='cred-cycle'");
    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", { db, notificationId: n2Id }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 403 && e.code === "MANUAL_DISABLED",
    );
    await db.execute("UPDATE music_credential_contributions SET manual_disabled=0 WHERE credential_id='cred-cycle'");

    // 8) 凭据已被管理员手动恢复启用后点击 n2：不再调上游，直接落库 completed
    await db.execute("UPDATE music_source_credentials SET enabled=1,last_error=NULL WHERE id='cred-cycle'");
    const rAlready = await appealCredential20028("u-owner", "cred-cycle", {
      db,
      notificationId: n2Id,
      fetcher: async () => {
        upstreamCalls += 1;
        return Response.json(OK_KG_BODY);
      },
    });
    assert.equal(rAlready.status, "already_enabled");
    assert.equal(rAlready.actionState?.status, "completed");
    assert.equal(upstreamCalls, 1);

    // 9) 第三轮异常未处理时进入第四轮异常 -> 第三轮自动置为 expired 且不可再执行
    const d3 = await disableCredentialFor20028(db, "cred-cycle", { trigger: "scheduled", now: now + 120_000 });
    assert.equal(d3.notified, true);
    const n3Id = (await db.queryOne<{ id: string }>(
      "SELECT id FROM user_notifications WHERE user_id='u-owner' AND id NOT IN (?,?) ORDER BY created_at DESC LIMIT 1",
      [n1Id, n2Id],
    ))!.id;
    // 模拟未处理 n3 直接被管理员重启用后再遇 20028
    await db.execute("UPDATE music_source_credentials SET enabled=1,last_error=NULL WHERE id='cred-cycle'");
    const d4 = await disableCredentialFor20028(db, "cred-cycle", { trigger: "scheduled", now: now + 180_000 });
    assert.equal(d4.notified, true);
    const n3Detail = await getClientNotificationDetail("u-owner", n3Id, false, db);
    const n3Uri = `pm://action/appeal_20028?credentialId=cred-cycle&notificationId=${n3Id}`;
    assert.equal(n3Detail.actionStates?.[n3Uri]?.status, "expired");
    assert.equal(n3Detail.actionStates?.[n3Uri]?.executable, false);
    await assert.rejects(
      appealCredential20028("u-owner", "cred-cycle", { db, notificationId: n3Id }),
      (e: unknown) => e instanceof Appeal20028Error && e.status === 409 && e.code === "ACTION_EXPIRED",
    );

    // 10) 软删除通知同步清理 notification_action_states
    assert.equal(await adminSoftDeleteUserNotification(n1Id, now + 200_000, db), true);
    const orphan = await db.queryOne("SELECT notification_id FROM notification_action_states WHERE notification_id=?", [n1Id]);
    assert.equal(orphan, null);
  } finally {
    await db.close();
  }
});

test("管理员 20028 解除禁用：恢复投稿/自建凭据、更新通知动作、幂等且拦截已撤回投稿", async () => {
  const db = await createFixture();
  try {
    const now = Date.now();
    await seedContributedKg(db, "u-restore", "cred-restore", now, "kg");
    const store = new MusicCredentialStore(db);
    const adminId = await store.create({
      source: "kg",
      name: "自建-restore",
      cookie: "token=t-admin-restore; userid=3001; dfid=df-admin-restore",
      priority: 1,
    });

    // 1) 投稿凭据因 20028 禁用并发送通知
    const d1 = await disableCredentialFor20028(db, "cred-restore", { trigger: "admin_20028", actor: "admin", now });
    assert.equal(d1.disabled, true);
    assert.equal(d1.notified, true);
    const notif = await db.queryOne<{ id: string }>(
      "SELECT id FROM user_notifications WHERE user_id='u-restore' ORDER BY created_at DESC LIMIT 1",
    );
    assert.ok(notif?.id);

    // 2) 管理员解除禁用 -> 恢复启用、清空 last_error、恢复 check_status 与巡检时间、通知动作置为 completed
    const r1 = await restoreCredentialFor20028(db, "cred-restore", { actor: "admin", now: now + 5_000 });
    assert.deepEqual(r1, { restored: true, alreadyNormal: false });
    const credAfter = await store.read("cred-restore");
    assert.equal(Number(credAfter?.enabled), 1);
    assert.equal(credAfter?.status, "healthy");
    assert.equal(credAfter?.last_error, null);
    const contribAfter = await db.queryOne<{ check_status: string; next_check_at: number | null; manual_disabled: number }>(
      "SELECT check_status,next_check_at,manual_disabled FROM music_credential_contributions WHERE credential_id='cred-restore'",
    );
    assert.equal(contribAfter?.check_status, "passed");
    assert.ok(contribAfter?.next_check_at && Number(contribAfter.next_check_at) > now + 5_000);
    assert.equal(Number(contribAfter?.manual_disabled), 0);

    const notifDetail = await getClientNotificationDetail("u-restore", notif!.id, false, db);
    const notifUri = `pm://action/appeal_20028?credentialId=cred-restore&notificationId=${notif!.id}`;
    assert.equal(notifDetail.actionStates?.[notifUri]?.status, "completed");
    assert.equal(notifDetail.actionStates?.[notifUri]?.label, "已启用");

    const logRow = await db.queryOne<{ trigger_type: string; result: string; actor: string | null }>(
      "SELECT trigger_type,result,actor FROM music_credential_validation_logs WHERE credential_id='cred-restore' AND trigger_type='admin_20028_restore'",
    );
    assert.equal(logRow?.result, "passed");
    assert.equal(logRow?.actor, "admin");

    // 3) 重复解除禁用 -> 幂等返回 alreadyNormal
    const r2 = await restoreCredentialFor20028(db, "cred-restore", { actor: "admin", now: now + 10_000 });
    assert.deepEqual(r2, { restored: false, alreadyNormal: true });

    // 4) 自建凭据 20028 禁用后解除禁用
    const dAdmin = await disableCredentialFor20028(db, adminId, { trigger: "admin_20028", actor: "admin", now: now + 15_000 });
    assert.equal(dAdmin.disabled, true);
    const rAdmin = await restoreCredentialFor20028(db, adminId, { actor: "admin", now: now + 20_000 });
    assert.deepEqual(rAdmin, { restored: true, alreadyNormal: false });
    const adminAfter = await store.read(adminId);
    assert.equal(Number(adminAfter?.enabled), 1);
    assert.equal(adminAfter?.last_error, null);

    // 5) 已撤回投稿拒绝解除禁用
    await db.execute("UPDATE music_credential_contributions SET withdrawn_at=? WHERE credential_id='cred-restore'", [now + 25_000]);
    await assert.rejects(
      restoreCredentialFor20028(db, "cred-restore", { actor: "admin", now: now + 30_000 }),
      (e: unknown) => e instanceof Restore20028Error && e.status === 409,
    );
  } finally {
    await db.close();
  }
});
