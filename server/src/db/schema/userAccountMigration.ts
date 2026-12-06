import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaTable } from "./types";

export const userAccountSchemaVersion = 28;

const columns = [
  { name: "gender", type: "VARCHAR(24)", sqliteType: "TEXT", nullable: true },
  { name: "birthday", type: "VARCHAR(10)", sqliteType: "TEXT", nullable: true },
  { name: "display_name", type: "VARCHAR(32)", sqliteType: "TEXT", nullable: true },
  { name: "bio", type: "VARCHAR(160)", sqliteType: "TEXT", nullable: true },
  { name: "account_status", type: "VARCHAR(16)", sqliteType: "TEXT", nullable: false, default: "'active'" },
  { name: "ban_expires_at", type: "BIGINT", sqliteType: "INTEGER", nullable: true },
] as const;

const mysqlDdl = columns.map(column =>
  "`" + column.name + "` " + column.type +
  (column.nullable ? " NULL" : " NOT NULL") +
  ("default" in column ? " DEFAULT " + column.default : ""),
);

export function withUserAccountColumns(table: SchemaTable): SchemaTable {
  return {
    ...table,
    columns: [...table.columns, ...columns],
    createSql: table.createSql.replace(/,\n  PRIMARY KEY/, ",\n  " + mysqlDdl.join(",\n  ") + ",\n  PRIMARY KEY"),
  };
}

export async function upgradeSqliteUserAccount(tx: DbTransaction): Promise<void> {
  const existing = new Set((await tx.query<{ name: string }>("PRAGMA table_info(users)")).map(row => row.name));
  if (!existing.size) return;
  for (const column of columns) {
    if (existing.has(column.name)) continue;
    const declaration = "default" in column ? " NOT NULL DEFAULT " + column.default : "";
    await tx.execute("ALTER TABLE users ADD COLUMN " + column.name + " " + column.sqliteType + declaration);
  }
}

export async function upgradeMysqlUserAccount(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
  table: SchemaTable,
): Promise<void> {
  const version = userAccountSchemaVersion;
  const task = "upgrade-v28-user-account";
  const objects = JSON.stringify(["users"]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
      !["applying", "failed"].includes(ledger.status) || ledger.created_objects_json !== objects)) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "用户资料升级账本不匹配");
  }
  const existing = new Set((await client.query<{ name: string }>(
    "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users'",
  )).map(row => row.name));
  if (!ledger && columns.some(column => existing.has(column.name))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", "用户资料字段已存在但未登记升级");
  }
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
    [version, fingerprint, "applying", task, objects, Date.now()]);
  try {
    const additions = mysqlDdl.filter((_, index) => !existing.has(columns[index].name));
    if (additions.length) await client.execute("ALTER TABLE users ADD COLUMN " + additions.join(", ADD COLUMN "));
    await validate(client, table.name, table.createSql);
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), version]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => undefined);
    throw error;
  }
}
