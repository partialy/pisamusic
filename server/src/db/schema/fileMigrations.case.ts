import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { validateCopySource } from "../../operations/databaseCopy";
import { initSchema } from "../appDb";
import { SqliteClient } from "../core/sqliteClient";
import { initializeSqliteSchemaMetadata, SCHEMA_VERSION } from "./runner";

test("早期 v26 文件迁移表启动升级后保留任务并可创建新明细", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  const table = "file_migration_items";
  try {
    initSchema(raw);
    raw.exec(`
      CREATE TABLE schema_migrations (version INTEGER PRIMARY KEY, fingerprint TEXT NOT NULL, status TEXT NOT NULL,
        started_at INTEGER NOT NULL, completed_at INTEGER NOT NULL);
      INSERT INTO schema_migrations VALUES (26, 'old-v26', 'applied', 0, 0);
      ALTER TABLE ${table} DROP COLUMN source_deleted_at;
      ALTER TABLE ${table} DROP COLUMN source_deleted_by;
    `);
    const oldColumns = raw.prepare(`PRAGMA table_info(${table})`).all().map(row => String(row.name));
    validateCopySource([{ name: table, columns: oldColumns, primaryKey: ["job_id", "file_id"], count: 1 }]);
    const fixture: Record<string, string | number> = {
      job_id: "job", file_id: "old-file", group_id: "old-file", state: "switched",
      file_size: 15, lease_until: 0, switched_at: 1, delete_after: 2, has_old_link: 0,
    };
    const insertLegacy = `INSERT INTO ${table}(${oldColumns.join(",")}) VALUES(${oldColumns.map(() => "?").join(",")})`;
    raw.prepare(insertLegacy).run(...oldColumns.map(name => fixture[name] ?? ""));
    assert.throws(() => raw.prepare(`UPDATE ${table} SET source_deleted_at=0`), /no such column/);

    await initializeSqliteSchemaMetadata(db);
    await initializeSqliteSchemaMetadata(db);
    assert.equal((await db.queryOne<{ version: number }>("SELECT MAX(version) AS version FROM schema_migrations"))?.version, SCHEMA_VERSION);
    const before = await db.queryOne<{ state: string; source_deleted_at: number; source_deleted_by: string }>(
      `SELECT state,source_deleted_at,source_deleted_by FROM ${table} WHERE file_id='old-file'`);
    assert.equal(before?.state, "switched");
    assert.equal(before?.source_deleted_at, 0);
    assert.equal(before?.source_deleted_by, "");

    const newColumns = [...oldColumns, "source_deleted_at", "source_deleted_by"];
    const newRecord: typeof fixture = { ...fixture, file_id: "new-file", state: "queued", source_deleted_at: 0, source_deleted_by: "" };
    await db.execute(`INSERT INTO ${table}(${newColumns.join(",")}) VALUES(${newColumns.map(() => "?").join(",")})`,
      newColumns.map(name => newRecord[name] ?? ""));
    assert.equal((await db.queryOne<{ total: number }>(`SELECT COUNT(*) AS total FROM ${table}`))?.total, 2);
  } finally {
    await db.close();
  }
});
