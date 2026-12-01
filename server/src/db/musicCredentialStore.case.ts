import assert from "node:assert/strict";
import { test } from "node:test";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "./core/sqliteClient";
import { MusicCredentialStore } from "./musicCredentialStore";
import { MUSIC_CREDENTIAL_SQL } from "./schema/musicCredentialSchema";
import { musicCredentialTables } from "./schema/mysql/musicCredentials";

test("SQLite 凭据持久化、脱敏、版本冲突及刷新成功时间", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec(MUSIC_CREDENTIAL_SQL);
    for (const table of musicCredentialTables) {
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
    raw.exec(MUSIC_CREDENTIAL_SQL);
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
