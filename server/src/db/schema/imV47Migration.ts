import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import {
  imMessagesTable,
  imMessagesV47ExtraCols,
  imSettingsTable,
  imSettingsV47ExtraCols,
} from "./imSchema";
import type { SchemaColumn } from "./types";

const TARGETS = [
  { table: "im_settings", cols: imSettingsV47ExtraCols, createSql: imSettingsTable.createSql },
  { table: "im_messages", cols: imMessagesV47ExtraCols, createSql: imMessagesTable.createSql },
] as const;

function sqliteAddColSql(table: string, col: SchemaColumn): string {
  const parts = [col.name, col.sqliteType ?? "TEXT", col.nullable ? "" : "NOT NULL"].filter(Boolean);
  if (col.default !== undefined) parts.push(`DEFAULT ${col.default}`);
  return `ALTER TABLE ${table} ADD COLUMN ${parts.join(" ")}`;
}

function mysqlColDdl(col: SchemaColumn): string {
  const parts = ["`" + col.name + "`", col.type, col.nullable ? "NULL" : "NOT NULL"];
  if (col.default !== undefined) parts.push(`DEFAULT ${col.default}`);
  return parts.join(" ");
}

export async function upgradeSqliteImV47(tx: DbTransaction): Promise<void> {
  for (const target of TARGETS) {
    const existing = new Set(
      (await tx.query<{ name: string }>(`PRAGMA table_info(${target.table})`)).map((row) => row.name),
    );
    if (!existing.size) continue;
    for (const col of target.cols) {
      if (!existing.has(col.name)) {
        await tx.execute(sqliteAddColSql(target.table, col));
      }
    }
  }
}

export async function upgradeMysqlImV47(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, sql: string) => Promise<void>,
): Promise<void> {
  const version = 47;
  const task = "upgrade-v47-im-attachments-and-moderation";
  const objects = JSON.stringify(TARGETS.map((t) => t.table));
  const ledger = await client.queryOne<{
    status: string;
    task_id: string;
    fingerprint: string;
    created_objects_json: string;
  }>(
    "SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?",
    [version],
  );
  if (
    ledger &&
    (ledger.task_id !== task ||
      ledger.fingerprint !== fingerprint ||
      ledger.created_objects_json !== objects ||
      !["failed", "applying"].includes(ledger.status))
  ) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "IM 附件与消息治理迁移账本不匹配");
  }

  const existingByTable = new Map<string, Set<string>>();
  for (const target of TARGETS) {
    const existing = new Set(
      (
        await client.query<{ name: string }>(
          "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",
          [target.table],
        )
      ).map((row) => row.name),
    );
    if (!existing.size || (!ledger && target.cols.some((col) => existing.has(col.name)))) {
      throw new DatabaseError("DB_SCHEMA_CONFLICT", `IM 表结构异常：${target.table}`);
    }
    existingByTable.set(target.table, existing);
  }

  if (ledger) {
    await client.execute(
      "UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?",
      [version],
    );
  } else {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [version, fingerprint, "applying", task, objects, Date.now()],
    );
  }

  try {
    for (const target of TARGETS) {
      const existing = existingByTable.get(target.table)!;
      const missing = target.cols.filter((col) => !existing.has(col.name));
      if (missing.length) {
        await client.execute(
          `ALTER TABLE \`${target.table}\` ` + missing.map((col) => `ADD COLUMN ${mysqlColDdl(col)}`).join(", "),
        );
      }
      await validate(client, target.table, target.createSql);
    }
    await client.execute(
      "UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?",
      [Date.now(), version],
    );
  } catch (error) {
    await client
      .execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version])
      .catch(() => undefined);
    throw error;
  }
}
