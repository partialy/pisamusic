import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import { imSettingsTableV46, imSettingsV46ExtraCols } from "./imSchema";
import type { SchemaColumn } from "./types";

const TABLE = "im_settings";

function sqliteAddColSql(col: SchemaColumn): string {
  const parts = [col.name, col.sqliteType ?? "TEXT", col.nullable ? "" : "NOT NULL"].filter(Boolean);
  if (col.default !== undefined) parts.push(`DEFAULT ${col.default}`);
  return `ALTER TABLE ${TABLE} ADD COLUMN ${parts.join(" ")}`;
}

function mysqlColDdl(col: SchemaColumn): string {
  const parts = ["`" + col.name + "`", col.type, col.nullable ? "NULL" : "NOT NULL"];
  if (col.default !== undefined) parts.push(`DEFAULT ${col.default}`);
  return parts.join(" ");
}

export async function upgradeSqliteImSettingsV46(tx: DbTransaction): Promise<void> {
  const existing = new Set(
    (await tx.query<{ name: string }>(`PRAGMA table_info(${TABLE})`)).map((row) => row.name),
  );
  if (!existing.size) return;
  for (const col of imSettingsV46ExtraCols) {
    if (!existing.has(col.name)) {
      await tx.execute(sqliteAddColSql(col));
    }
  }
}

export async function upgradeMysqlImSettingsV46(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, sql: string) => Promise<void>,
): Promise<void> {
  const version = 46;
  const task = "upgrade-v46-im-persistent-ws-and-notify";
  const objects = JSON.stringify([TABLE]);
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
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "IM 长连接与通知配置迁移账本不匹配");
  }

  const existing = new Set(
    (
      await client.query<{ name: string }>(
        "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",
        [TABLE],
      )
    ).map((row) => row.name),
  );
  if (!existing.size || (!ledger && imSettingsV46ExtraCols.some((col) => existing.has(col.name)))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", `IM 配置表结构异常：${TABLE}`);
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
    const missing = imSettingsV46ExtraCols.filter((col) => !existing.has(col.name));
    if (missing.length) {
      await client.execute(
        `ALTER TABLE \`${TABLE}\` ` + missing.map((col) => `ADD COLUMN ${mysqlColDdl(col)}`).join(", "),
      );
    }
    await validate(client, TABLE, imSettingsTableV46.createSql);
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
