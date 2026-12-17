
import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import { extractPmDocPlainText, extractPmDocSummary, serializeStoredPmDoc } from "../../services/pmDocService";
import { legacyFaqToPmDoc } from "./pmDocV48Migration";
import { faqTables } from "./mysql/faqItems";
import { faqPublicIndex, faqV2Columns, mysqlColumn, mysqlIndex, qaSqliteStatements, qaTables, sqliteColumn, sqliteIndex, withFaqV2Columns } from "./mysql/faqV2";

type LegacyRow = { id: string; type: "text" | "article"; answer_html: string; blocks_json: string };

async function backfillFaqV2(db: DbTransaction, predicate: string) {
  let after = "";
  for (;;) {
    const rows = await db.query<LegacyRow>(
      "SELECT id,type,answer_html,blocks_json FROM faq_items WHERE " + predicate + " AND id>? ORDER BY id LIMIT 25", [after]);
    if (!rows.length) return;
    for (const row of rows) {
      const doc = legacyFaqToPmDoc("", row.type === "article" ? row.blocks_json : "", row.answer_html);
      await db.execute(
        "UPDATE faq_items SET answer_summary=?,plain_text=?,content_json=?,answered_at=updated_at,status=CASE WHEN visible=1 THEN 'published' ELSE 'hidden' END WHERE id=?",
        [extractPmDocSummary(doc, 200), extractPmDocPlainText(doc), serializeStoredPmDoc(doc), row.id]);
      after = row.id;
    }
  }
}

export async function upgradeSqliteFaqV2(db: DbTransaction) {
  const columns = await db.query<{ name: string }>("PRAGMA table_info(faq_items)");
  if (!columns.length) throw new DatabaseError("DB_SCHEMA_CONFLICT", "缺少 FAQ 基础表");
  const known = new Set(columns.map(column => column.name));
  for (const column of faqV2Columns) {
    if (!known.has(column.name)) await db.execute("ALTER TABLE faq_items ADD COLUMN " + sqliteColumn(column, true));
  }
  for (const statement of [sqliteIndex("faq_items", faqPublicIndex), ...qaSqliteStatements]) await db.execute(statement);
  await backfillFaqV2(db, "content_json=''");
}

export async function upgradeMysqlFaqV2(client: DbClient, fingerprint: string,
  validate: (db: DbClient, name: string, sql: string) => Promise<void>) {
  const version = 41;
  const task = "upgrade-v41-faq-v2";
  const objects = JSON.stringify(["faq_items", ...qaTables.map(table => table.name)]);
  const ledger = await client.queryOne<{ status: string; task_id: string; fingerprint: string; created_objects_json: string }>(
    "SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
    ledger.created_objects_json !== objects || !["applying", "failed"].includes(ledger.status))) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "FAQ V2 升级账本不匹配");
  }

  const base = faqTables[0]!;
  const staged = withFaqV2Columns(base, true);
  const final = withFaqV2Columns(base);
  const added = await client.queryOne<{ nullable: string }>(
    "SELECT IS_NULLABLE AS nullable FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='faq_items' AND COLUMN_NAME='content_json'");
  if (added && !ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", "FAQ V2 字段尚未登记到迁移账本");
  await validate(client, base.name, (added ? (added.nullable === "YES" ? staged : final) : base).createSql);

  const existing = new Set<string>();
  for (const table of qaTables) {
    if (await client.queryOne("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [table.name])) {
      if (!ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", table.name + " 尚未登记到迁移账本");
      await validate(client, table.name, table.createSql);
      existing.add(table.name);
    }
  }
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  else await client.execute(
    "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
    [version, fingerprint, "applying", task, objects, Date.now()]);
  try {
    if (!added) {
      await client.execute("ALTER TABLE faq_items " +
        [...faqV2Columns.map(column => "ADD COLUMN " + mysqlColumn(column, true)), "ADD " + mysqlIndex(faqPublicIndex)].join(", "));
    }
    if (!added || added.nullable === "YES") {
      await validate(client, base.name, staged.createSql);
      await backfillFaqV2(client, "content_json IS NULL");
      await client.execute("ALTER TABLE faq_items " +
        faqV2Columns.filter(column => column.type === "LONGTEXT").map(column => "MODIFY COLUMN " + mysqlColumn(column)).join(", "));
    }
    await validate(client, base.name, final.createSql);
    for (const table of qaTables) {
      if (!existing.has(table.name)) await client.execute(table.createSql);
      await validate(client, table.name, table.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), version]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => undefined);
    throw error;
  }
}
