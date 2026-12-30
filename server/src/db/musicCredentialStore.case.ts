import assert from "node:assert/strict";
import { test } from "node:test";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "./core/sqliteClient";
import { MusicCredentialStore } from "./musicCredentialStore";
import { MUSIC_CREDENTIAL_SQL } from "./schema/musicCredentialSchema";
import { SCHEDULED_TASK_SQL } from "./schema/scheduledTaskSchema";
import { withMusicCredentialDiagnosticV57Columns } from "./schema/musicCredentialDiagnosticV57Migration";
import { musicCredentialTables } from "./schema/mysql/musicCredentials";
import type { CredentialDiagnosticResult, CredentialDiagnosticStep } from "../services/musicCredentials/diagnosticTypes";

test("账号检测可读取上次结果且旧账号版本不可覆盖", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");

    const store = new MusicCredentialStore(db);
    const id = await store.create({ source: "qq", name: "检测账号", cookie: "uin=123; qm_keyst=old", enabled: false });
    const result: CredentialDiagnosticResult = { mode: "profile", status: "valid", message: "已获取用户信息", checkedAt: Date.now(),
      profile: { accountId: "123", nickname: "检测账号", avatarUrl: "https://q1.qlogo.cn/avatar", isVip: true } };
    assert.deepEqual(await store.readDiagnostic(id), { source: "qq", lastResult: null });
    assert.equal(await store.saveDiagnostic(id, 1, result), true);
    assert.deepEqual(await store.readDiagnosticResponse(id, result.checkedAt), { steps: [] });
    const steps: CredentialDiagnosticStep[] = [{ path: "/qq/user/get_vip_info", response: {
      status: 200, headers: {}, setCookies: [], body: "private-response-sample", truncated: false,
    } }];
    assert.equal(await store.saveDiagnostic(id, 1, result, steps), true);
    assert.equal(String(raw.prepare("SELECT value_json FROM runtime_configs").get()?.value_json).includes("private-response-sample"), false);
    assert.deepEqual(await store.readDiagnosticResponse(id, result.checkedAt), { steps });
    assert.deepEqual(await store.readDiagnosticResponse(id, result.checkedAt + 1), { steps: null });
    assert.deepEqual(await store.readDiagnostic(id), { source: "qq", lastResult: result });
    assert.equal((await store.read(id))?.status, "pending");
    assert.equal((await store.read(id))?.request_count, 0);
    assert.equal(await store.replaceCookie(id, 1, "uin=456; qm_keyst=new"), true);
    assert.equal(await store.saveDiagnostic(id, 1, result), false);
    assert.deepEqual(await store.readDiagnostic(id), { source: "qq", lastResult: null });
    assert.deepEqual(await store.readDiagnosticResponse(id, result.checkedAt), { steps: null });
    assert.equal(await store.deleteAccount(id), true);
    assert.equal(await store.readDiagnostic(id), null);
    assert.equal(Number(raw.prepare("SELECT COUNT(*) AS records FROM runtime_configs").get()?.records), 0);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("SQLite 凭据持久化、脱敏、版本冲突及刷新成功时间", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    for (const table of musicCredentialTables.map(withMusicCredentialDiagnosticV57Columns)) {
      const actual = raw.prepare("PRAGMA table_info(" + table.name + ")").all();
      assert.deepEqual(actual.map(row => row.name), table.columns.map(column => column.name));
    }
    const store = new MusicCredentialStore(db);
    const id = await store.create({ source: "wy", name: "测试账号", cookie: "MUSIC_U=a=b; unknown=" });
    const rows = await store.list("wy");
    assert.equal(rows.length, 1);
    assert.equal(rows[0]?.status, "pending");
    assert.equal("cookie_encrypted" in rows[0]!, false);
    assert.equal((await store.readSecret(id))?.cookie, "MUSIC_U=a=b; unknown=");
    const encrypted = raw.prepare("SELECT cookie_encrypted FROM music_source_credentials WHERE id=?").get(id);
    assert.equal(String(encrypted?.cookie_encrypted).includes("MUSIC_U"), false);
    assert.equal(await store.replaceCookie(id, 1, "MUSIC_U=new; unknown=", true), true);
    assert.equal(await store.replaceCookie(id, 1, "MUSIC_U=stale", true), false);
    assert.equal((await store.readSecret(id))?.cookie, "MUSIC_U=new; unknown=");
    assert.equal((await store.read(id))?.status, "healthy");
    assert.ok((await store.read(id))?.last_refresh_at);
    assert.equal(await store.updateAccount(id, 2, { name: "备用", enabled: false, priority: 1 }), true);
    assert.equal((await store.read(id))?.enabled, 0);
    assert.equal((await store.read(id))?.revision, 3);
    assert.equal(Number(raw.prepare("SELECT COUNT(*) n FROM music_source_credential_logs").get()?.n), 3);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("KG/WY/QQ 新增、更换和编辑共用加密密钥，缺失或错误密钥不写入任何记录", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    const store = new MusicCredentialStore(db);
    const cases = [
      { source: "kg", cookie: "token=old; userid=12; other=a=b", next: "token=new; userid=12; other=a=b" },
      { source: "wy", cookie: "MUSIC_U=old; other=a=b", next: "MUSIC_U=new; other=a=b" },
      { source: "qq", cookie: "uin=12345; qm_keyst=old; qqmusic_key=old; other=a=b", next: "uin=12345; qm_keyst=new; qqmusic_key=new; other=a=b" },
    ] as const;
    for (const entry of cases) {
      delete process.env.MUSIC_CREDENTIALS_KEY;
      await assert.rejects(store.create({ ...entry, name: "测试账号" }), { name: "CredentialKeyError", reason: "missing" });
      process.env.MUSIC_CREDENTIALS_KEY = "invalid";
      await assert.rejects(store.create({ ...entry, name: "测试账号" }), { name: "CredentialKeyError", reason: "invalid" });
      assert.equal((await store.list(entry.source)).length, 0);
      process.env.MUSIC_CREDENTIALS_KEY = "e".repeat(64);
      const id = await store.create({ ...entry, name: "测试账号" });
      assert.equal((await store.readSecret(id))?.cookie, entry.cookie);
      assert.equal("cookie_encrypted" in (await store.list(entry.source))[0]!, false);
      delete process.env.MUSIC_CREDENTIALS_KEY;
      await assert.rejects(store.replaceCookie(id, 1, entry.next), { name: "CredentialKeyError", reason: "missing" });
      process.env.MUSIC_CREDENTIALS_KEY = "e".repeat(64);
      assert.equal((await store.readSecret(id))?.cookie, entry.cookie);
      assert.equal(await store.replaceCookie(id, 1, entry.next), true);
      assert.equal((await store.readSecret(id))?.cookie, entry.next);
      assert.equal(await store.updateAccount(id, 2, { name: "备用账号", enabled: false, priority: 2 }), true);
      assert.equal((await store.read(id))?.enabled, 0);
    }
    assert.equal(Number(raw.prepare("SELECT COUNT(*) n FROM music_source_credential_logs").get()?.n), 9);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});

test("主表检测快照支持当前/上一状态轮转，且检测异常不覆盖既有快照", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL + SCHEDULED_TASK_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db);
    const id = await store.create({ source: "qq", name: "快照测试", cookie: "uin=123; qm_keyst=old" });
    const t1 = 1_798_600_000_000;
    const t2 = t1 + 60_000;
    const t3 = t2 + 60_000;
    const first: CredentialDiagnosticResult = {
      mode: "profile", status: "valid", message: "已获取用户信息", checkedAt: t1,
      profile: {
        accountId: "123", nickname: "A", avatarUrl: null, isVip: true,
        vipExpiresAt: t1 + 86_400_000,
        detail: { svip: true, vip: true, hugeVip: false, hugeVipEnd: null },
      },
    };
    assert.equal(await store.saveDiagnostic(id, 1, first), true);
    let row = await store.read(id);
    assert.equal(row?.diagnostic_updated_at, t1);
    assert.equal(row?.prev_diagnostic_data_json, null);
    assert.equal(JSON.parse(row!.diagnostic_data_json!).recognized.svip, true);

    // 检测异常（unavailable）不覆盖既有快照，也不触发轮转
    const unavailable: CredentialDiagnosticResult = {
      mode: "profile", status: "unavailable", message: "上游超时", checkedAt: t2,
    };
    assert.equal(await store.saveDiagnostic(id, 1, unavailable), true);
    row = await store.read(id);
    assert.equal(row?.diagnostic_updated_at, t1);
    assert.equal(row?.prev_diagnostic_data_json, null);
    assert.equal(JSON.parse(row!.diagnostic_data_json!).checkedAt, t1);

    // 第二次有效检测：旧数据移入 prev_diagnostic_data_json，新数据写入 diagnostic_data_json
    const second: CredentialDiagnosticResult = {
      mode: "profile", status: "valid", message: "已获取用户信息", checkedAt: t3,
      profile: {
        accountId: "123", nickname: "A", avatarUrl: null, isVip: false,
        detail: { svip: false, vip: false, hugeVip: false, hugeVipEnd: null },
      },
    };
    assert.equal(await store.saveDiagnostic(id, 1, second), true);
    row = await store.read(id);
    assert.equal(row?.diagnostic_updated_at, t3);
    assert.equal(JSON.parse(row!.prev_diagnostic_data_json!).checkedAt, t1);
    assert.equal(JSON.parse(row!.prev_diagnostic_data_json!).isVip, true);
    assert.equal(JSON.parse(row!.diagnostic_data_json!).checkedAt, t3);
    assert.equal(JSON.parse(row!.diagnostic_data_json!).isVip, false);
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});
