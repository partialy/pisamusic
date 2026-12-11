import assert from "node:assert/strict";
import test from "node:test";
import { openSqliteClient } from "../db/core/sqliteClient";
import { createConfigManager } from "./configManager";
import { DEFINITION_MAP } from "./configDefinitions";
import { INTERFACE_MANAGEMENT_URL_KEY as key, normalizeInterfaceManagementUrl as normalize } from "./interfaceManagement";

test("接口面板地址只允许无认证信息的 HTTP/HTTPS 地址", () => {
  assert.equal(normalize("  https://music.example.com/admin/  "), "https://music.example.com/admin/");
  assert.equal(normalize("http://192.168.1.10:3200"), "http://192.168.1.10:3200/");
  assert.equal(normalize(""), "");
  for (const input of [undefined, null, 42, "javascript:alert(1)", "//example.com", "https://user:pass@example.com", "https://example.com/?token=a", "https://example.com/#hash", "https://", "https://example.com/a b"]) {
    assert.throws(() => normalize(input));
  }
});

test("接口面板地址持久化、清除及通用配置隔离", async () => {
  const db = openSqliteClient(":memory:");
  try {
    await db.execute("CREATE TABLE runtime_configs (key TEXT PRIMARY KEY, name TEXT, value_json TEXT NOT NULL, updated_at INTEGER NOT NULL)");
    const definitions = [DEFINITION_MAP.get(key)!];
    const manager = createConfigManager(db, definitions);
    await manager.initialize();
    assert.equal(manager.get(key, ""), "");
    const url = normalize("https://music.example.com/admin");
    await manager.setMany([{ key, value: url }]);
    const reloaded = createConfigManager(db, definitions);
    await reloaded.initialize();
    assert.equal(reloaded.get(key, ""), url);
    assert.equal(key in reloaded.getAdminSnapshot(), false);
    assert.equal(reloaded.getAllDTOs().length, 0);
    await assert.rejects(reloaded.setManyFromAdmin([{ key, value: "" }]));
    await assert.rejects(reloaded.setMany([{ key, value: "javascript:alert(1)" }]));
    await reloaded.setMany([{ key, value: "" }]);
    await manager.initialize();
    assert.equal(manager.get(key, ""), "");
  } finally { await db.close(); }
});
