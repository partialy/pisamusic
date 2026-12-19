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
  appealCredential20028,
  disableCredentialFor20028,
  is20028Response,
  probeCredential20028Single,
  runCredential20028Check,
} from "./kg20028Service";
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
