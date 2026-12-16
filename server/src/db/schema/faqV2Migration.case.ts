
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { CREATE_SQL, initSchema } from "../appDb";
import { APP_SHARE_TRACKING_SQL } from "../appShareTrackingSchema";
import { SqliteClient } from "../core/sqliteClient";
import type { DbClient, SqlParams } from "../core/types";
import { faqBlocks, readFaq } from "../faqStore";
import { upgradeMysqlFaqV2 } from "./faqV2Migration";
import { initializeSqliteSchemaMetadata, validateRecoveryTable } from "./runner";
import { prepareSqliteStartup } from "./sqliteStartup";
import { sqliteExpectedFingerprint, verifySqliteCatalog } from "./sqliteBaseline";
import { MYSQL_TABLES, MYSQL_TABLES_V40 } from "./mysql/tables";
import { faqV2Columns, qaTables, withFaqV2Columns } from "./mysql/faqV2";
import type { SchemaTable } from "./types";
import { schemaFingerprintV41 as schemaFingerprint, schemaFingerprintV40, SCHEMA_VERSION } from "./version";
import { readLatestLedger } from "./ledger";

test("SQLite v40 -> v41：旧文字与图文原样保留，迁移到可读取的结构化答案", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    initSchema(raw);
    await initializeSqliteSchemaMetadata(db);
    await db.execute("DROP TABLE im_user_mutes");
    await db.execute("DROP TABLE im_messages");
    await db.execute("DROP TABLE im_conversation_members");
    await db.execute("DROP TABLE im_conversations");
    await db.execute("DROP TABLE im_author_channel_profiles");
    await db.execute("DROP TABLE im_settings");
    await db.execute("DROP TABLE user_daily_activity");
    await db.execute("DROP TABLE admin_login_audit_logs");
    await db.execute("DROP TABLE qa_comments");
    await db.execute("DROP TABLE qa_user_questions");
    await db.execute("DROP INDEX idx_faq_items_status_sort");
    for (const column of faqV2Columns) await db.execute("ALTER TABLE faq_items DROP COLUMN " + column.name);
    await db.execute("UPDATE schema_migrations SET version=40,fingerprint=?", [schemaFingerprintV40]);
    const textId = randomUUID(), imageId = randomUUID(), fileId = randomUUID();
    const text = "<p>第一次 &amp; 说明</p><p>下一段<br>换行</p>";
    const image = JSON.stringify({ schemaVersion: 1, blocks: [
      { type: "html", html: "<p>图文步骤</p>" }, { type: "image", fileId, alt: "截图说明" },
    ] });
    const insert = "INSERT INTO faq_items(id,title,type,answer_html,blocks_json,plain_text,visible,sort_order,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)";
    await db.execute(insert, [textId, "文字问题", "text", text, "", "旧搜索快照", 1, 2, 30, 40]);
    await db.execute(insert, [imageId, "隐藏图文", "article", "", image, "旧图文搜索快照", 0, 3, 31, 41]);
    const fingerprint = sqliteExpectedFingerprint(CREATE_SQL, APP_SHARE_TRACKING_SQL);
    const boot = () => db.withSchemaLock(tx => prepareSqliteStartup(tx, fingerprint, async () => { throw Error("不能走历史基线"); }));
    await boot();
    await boot();
    assert.equal((await readLatestLedger(db))?.version, SCHEMA_VERSION);
    assert.equal((await verifySqliteCatalog(db)).passed, true);
    const migratedText = (await readFaq(textId, db))!;
    assert.equal(migratedText.answer_html, text);
    assert.equal(migratedText.status, "published");
    assert.equal(migratedText.answered_at, 40);
    assert.equal(migratedText.scope, "all");
    assert.equal(migratedText.answer_summary, "第一次 & 说明 下一段 换行");
    assert.deepEqual(faqBlocks(migratedText).map(block => block.content), ["第一次 & 说明", "下一段", "换行"]);
    const migratedImage = (await readFaq(imageId, db))!;
    assert.equal(migratedImage.blocks_json, image);
    assert.equal(migratedImage.status, "hidden");
    assert.equal(migratedImage.visible, 0);
    assert.deepEqual(faqBlocks(migratedImage)[1], { type: "image", fileId, alt: "截图说明", end_wrap: 1, sort: 1 });
  } finally { await db.close(); }
});

function catalog(table?: SchemaTable, kind?: "index" | "column") {
  if (!table) return [];
  if (kind === "column") return table.columns.map(column => ({
    name: column.name, type: column.type === "BIGINT" ? "bigint(20)" : column.type,
    nullable: column.nullable ? "YES" : "NO", extra: "",
  }));
  return [...table.createSql.matchAll(/(PRIMARY KEY|UNIQUE KEY\s+\x60([^\x60]+)\x60|KEY\s+\x60([^\x60]+)\x60)\s*\(([^)]+)\)/g)]
    .flatMap(match => [...match[4].matchAll(/\x60([^\x60]+)\x60/g)].map((column, i) => ({
      name: match[1] === "PRIMARY KEY" ? "PRIMARY" : match[2] ?? match[3], column: column[1], position: i + 1,
      nonUnique: /^(PRIMARY|UNIQUE)/.test(match[1]) ? 0 : 1, prefix: null,
    })));
}

test("MySQL 5.7 DDL 验证新增字段、复合索引与恢复阶段", async () => {
  const old = MYSQL_TABLES_V40.find(table => table.name === "faq_items")!;
  const next = MYSQL_TABLES.find(table => table.name === "faq_items")!;
  assert.notEqual(schemaFingerprint, schemaFingerprintV40);
  assert.ok(!old.columns.some(column => column.name === "content_json"));
  for (const table of [old, withFaqV2Columns(old, true), next, ...qaTables]) {
    assert.match(table.createSql, /ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC$/);
    assert.doesNotMatch(table.createSql, /LONGTEXT[^\n]*DEFAULT/);
    for (const index of catalog(table, "index")) {
      if (!("column" in index)) continue;
      const col = table.columns.find(column => column.name === index.column)!;
      assert.ok(Number(/VARCHAR\((\d+)\)/.exec(col.type)?.[1] ?? 0) <= 64);
    }
    const fake = {
      query: async (sql: string) => catalog(table, sql.includes("COLUMNS") ? "column" : "index"),
      queryOne: async () => ({ engine: "InnoDB" }),
    } as unknown as DbClient;
    await validateRecoveryTable(fake, table.name, table.createSql);
  }
});

test("MySQL v41 半途失败可续迁且拒收无账本结构", async () => {
  const old = MYSQL_TABLES_V40.find(table => table.name === "faq_items")!;
  const staged = withFaqV2Columns(old, true);
  const next = withFaqV2Columns(old);
  const tables = new Map([[old.name, old]]);
  let ledger: { status: string; task_id: string; fingerprint: string; created_objects_json: string } | undefined;
  let failOnce = true;
  let backfilled = false;
  const calls: string[] = [];
  const fixture = {
    dialect: "mysql",
    queryOne: async (sql: string, params: SqlParams = []) => {
      if (sql.includes("SELECT status,task_id")) return ledger ?? null;
      if (sql.includes("COLUMN_NAME='content_json'")) {
        const col = tables.get("faq_items")!.columns.find(column => column.name === "content_json");
        return col ? { nullable: col.nullable ? "YES" : "NO" } : null;
      }
      if (sql.includes("TABLE_NAME FROM")) return tables.has(String(params[0])) ? { name: params[0] } : null;
      return { engine: "InnoDB" };
    },
    query: async (sql: string, params: SqlParams = []) => {
      if (sql.includes("INFORMATION_SCHEMA.")) return catalog(tables.get(String(params[0])), sql.includes("COLUMNS") ? "column" : "index");
      if (sql.includes("content_json IS NULL")) return backfilled ? [] : [{ id: "fixture", type: "text", answer_html: "<p>旧答案</p>", blocks_json: "" }];
      throw Error("意外查询 " + sql);
    },
    execute: async (sql: string, params: SqlParams = []) => {
      calls.push(sql);
      if (sql.startsWith("INSERT INTO schema_migrations")) {
        ledger = { status: String(params[2]), task_id: String(params[3]), fingerprint: String(params[1]), created_objects_json: String(params[4]) };
      } else if (sql.includes("ADD COLUMN")) tables.set(old.name, staged);
      else if (sql.startsWith("UPDATE faq_items SET answer_summary")) {
        assert.equal(params[0], "旧答案"); backfilled = true;
      } else if (sql.includes("MODIFY COLUMN")) {
        assert.ok(backfilled);
        tables.set(old.name, next);
      } else if (sql.startsWith("CREATE TABLE")) {
        const table = qaTables.find(definition => definition.createSql === sql)!;
        if (table.name === "qa_comments" && failOnce) { failOnce = false; throw Error("模拟中断"); }
        tables.set(table.name, table);
      } else {
        ledger!.status = /SET status='([^']+)'/.exec(sql)![1];
      }
      return { affectedRows: 1 };
    },
  } as unknown as DbClient;
  await assert.rejects(upgradeMysqlFaqV2(fixture, schemaFingerprint, validateRecoveryTable), /模拟中断/);
  assert.equal(ledger?.status, "failed");
  await upgradeMysqlFaqV2(fixture, schemaFingerprint, validateRecoveryTable);
  assert.equal(ledger?.status, "applied");
  assert.equal(calls.filter(sql => sql.includes("ADD COLUMN")).length, 1);
  assert.equal(calls.filter(sql => sql.includes("MODIFY COLUMN")).length, 1);
  ledger = undefined;
  await assert.rejects(upgradeMysqlFaqV2(fixture, schemaFingerprint, validateRecoveryTable), /尚未登记/);
});
