import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { SqliteClient } from "../core/sqliteClient";
import { readLoginSettings, writeLoginSettings, validateLoginSettings } from "./musicCredentialLoginSettingsStore";

test("登录配置按音源持久化，重开数据库后可读取", async () => {
  const dir = mkdtempSync(join(tmpdir(), "pisa-login-settings-"));
  const path = join(dir, "test.db");
  let db: SqliteClient | undefined;
  try {
    const raw = new DatabaseSync(path);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    db = new SqliteClient(raw);
    assert.deepEqual(await readLoginSettings(db, "kg"), { baseUrl: "", sms: false });
    await writeLoginSettings(db, "kg", { baseUrl: "https://kg.example.invalid/api", sms: true });
    await writeLoginSettings(db, "wy", { baseUrl: "http://127.0.0.1:3101", sms: false });
    await db.close(); db = undefined;
    db = new SqliteClient(new DatabaseSync(path));
    assert.deepEqual(await readLoginSettings(db, "kg"), { baseUrl: "https://kg.example.invalid/api/", sms: true });
    assert.deepEqual(await readLoginSettings(db, "wy"), { baseUrl: "http://127.0.0.1:3101/", sms: false });
    assert.deepEqual(await readLoginSettings(db, "qq"), { baseUrl: "", sms: false });
    await writeLoginSettings(db, "kg", { baseUrl: "", sms: false });
    assert.deepEqual(await readLoginSettings(db, "kg"), { baseUrl: "", sms: false });
  } finally { if (db) await db.close(); rmSync(dir, { recursive: true, force: true }); }
});
test("拒绝非法地址、URL 内嵌凭据及无地址的短信开关", () => {
  for (const baseUrl of ["http://example.invalid/", "ftp://example.invalid/", "https://user:pass@example.invalid/", "https://example.invalid/?token=x", "https://example.invalid/#x"]) {
    assert.throws(() => validateLoginSettings({ baseUrl, sms: false }));
  }
  assert.throws(() => validateLoginSettings({ baseUrl: "", sms: true }));
});
