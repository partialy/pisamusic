import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MUSIC_CREDENTIAL_SQL } from "../../db/schema/musicCredentialSchema";
import { SCHEDULED_TASK_SQL } from "../../db/schema/scheduledTaskSchema";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { parseCookie } from "./cookie";
import { normalizedQqCookie, qqExpired, qqKeyTimes } from "./qqCredential";
import { mergeQqRefreshReply, refreshQqCookie } from "./qqRefresh";
import { boundRefreshTask, createBoundRefreshTask, defaultRefreshSchedule, scheduledRefreshAt } from "./credentialRefreshSchedule";
import { RefreshHistoryStore } from "./refreshHistory";

const old = "uin=o0012345; qm_keyst=old; psrf_qqopenid=abc; psrf_qqrefresh_token=old-refresh; psrf_qqaccess_token=old-access; psrf_qqunionid=old-union; psrf_access_token_expiresAt=1800000000; unknown=a=b";
const data = { musicid: 12345, str_musicid: "12345", musickey: "new=key", openid: "abc", refresh_token: "next-refresh",
  access_token: "next-access", unionid: "", expired_at: 1800000000, refresh_key: "new-refresh-key",
  musickey_create_time: 1796906146, key_expires_in: 259200, first_login: 0, bind_account_type: 2,
  need_refresh_key_in: 0, encrypt_uin: "euin-example", login_type: 2 };

test("QQ v0.9 刷新用标准 Cookie 并保存全部返回字段，旧网页登录格式仍可迁移", async () => {
  const normalized = normalizedQqCookie(old);
  assert.match(normalized, /musicid=12345/);
  assert.match(normalized, /refresh_token=old-refresh/);
  assert.doesNotMatch(normalized, /refresh_key|unknown|psrf/);
  const next = await refreshQqCookie(old, new URL("https://example.test/qq/"), undefined, { fetcher: async (url, init) => {
    const parsed = new URL(String(url));
    assert.equal(parsed.pathname, "/qq/login/refresh_credential");
    assert.equal([...parsed.searchParams.keys()].length, 0);
    const h = new Headers(init?.headers);
    assert.equal(h.get("Cookie"), normalized);
    assert.equal(h.get("X-ApiCache-Bypass"), "1");
    assert.equal(h.get("Cache-Control"), "no-store");
    return Response.json({ code: 0, msg: "ok", data });
  } });
  const pairs = Object.fromEntries(parseCookie(next).map(({ name, value }) => [name, value]));
  for (const [name, value] of Object.entries(data)) {
    if (name === "login_type") assert.equal(pairs.loginType, String(value));
    else assert.equal(pairs[name], String(value), name);
  }
  assert.equal(pairs.login_type, "1");
  assert.equal(pairs.qm_keyst, "new=key");
  assert.equal(pairs.qqmusic_key, "new=key");
  assert.equal(pairs.psrf_qqrefresh_token, "next-refresh");
  assert.equal(pairs.unknown, "a=b");
  assert.throws(() => mergeQqRefreshReply(old, { code: 0, data: { ...data, musicid: 999 } }));
  assert.throws(() => normalizedQqCookie("musicid=12; uin=13; musickey=k"));
});

test("QQ 过期判断识别明确布尔和 Python 信封，随机时间以签发时刻为起点", () => {
  assert.equal(qqExpired(200, { code: 0, data: { expired: false } }), false);
  assert.equal(qqExpired(200, { code: -1, msg: "操作失败", data: null }), false);
  assert.equal(qqExpired(200, { code: 0, msg: "ok", data: null }), true);
  assert.equal(qqExpired(502, { code: 0, msg: "ok", data: null }), undefined);
  const cookie = mergeQqRefreshReply(old, { code: 0, data });
  const times = qqKeyTimes(cookie)!;
  const schedule = defaultRefreshSchedule("qq");
  assert.equal(schedule.min_interval_ms, 40 * 3600000);
  const next = scheduledRefreshAt("qq", schedule, cookie, times.start + 3600000);
  assert.ok(next >= times.start + 40 * 3600000 && next <= times.start + 70 * 3600000);
});

test("绑定任务检查租约与凭证版本，暂停和删除会拦住在途结果", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "d".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db), tasks = new ScheduledTaskStore(db);
    const id = await store.create({ source: "qq", name: "示例", cookie: old });
    const first = await store.readSecret(id);
    const task = await db.transaction(tx => createBoundRefreshTask(tx, first!.row, first!.cookie, { immediate: true }));
    const lease = await tasks.claim();
    const pending = store.prepareRefreshWrite(first!.row, mergeQqRefreshReply(old, { code: 0, data }));
    assert.equal(await store.updateAccount(id, first!.row.revision, { name: "示例", enabled: false, priority: 0 }), true);
    assert.equal(await tasks.finish(lease!, { success: true, detail: {}, ...pending }), false);
    await tasks.release(lease!);
    assert.equal((await store.readSecret(id))?.cookie, old);
    assert.equal((await boundRefreshTask(db, id))?.status, "paused");
    assert.equal((await new RefreshHistoryStore(db).page(id, 0, 5)).total, 1);
    assert.equal(await store.deleteAccount(id), true);
    assert.equal(await tasks.read(task.id), null);
    assert.equal((await new RefreshHistoryStore(db).page(id, 0, 5)).total, 0);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});
