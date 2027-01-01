import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaColumn, SchemaTable } from "./types";

const tableNames = ["release_info", "update_history"] as const;
const column: SchemaColumn = {
  name: "min_supported_version", type: "VARCHAR(100)", nullable: true, sqliteType: "TEXT",
};

export function withAndroidUpdatePolicyV58(table: SchemaTable): SchemaTable {
  if (table.name !== "release_info" && table.name !== "update_history") return table;
  return {
    ...table,
    columns: [...table.columns, column],
    createSql: table.createSql.replace(/\n  PRIMARY KEY/, "\n  `min_supported_version` VARCHAR(100) NULL,\n  PRIMARY KEY"),
  };
}

export async function upgradeSqliteAndroidUpdatePolicyV58(tx: DbTransaction): Promise<void> {
  for (const name of tableNames) {
    const columns = await tx.query<{ name: string }>("PRAGMA table_info(" + name + ")");
    if (!columns.some((item) => item.name === column.name)) {
      await tx.execute("ALTER TABLE " + name + " ADD COLUMN min_supported_version TEXT");
    }
  }
}

export async function upgradeMysqlAndroidUpdatePolicyV58(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, sql: string) => Promise<void>,
  tables: readonly SchemaTable[],
): Promise<void> {
  const version = 58;
  const task = "upgrade-v58-android-update-minimum";
  const objects = JSON.stringify(tableNames);
  const ledger = await client.queryOne<{ status: string; task_id: string; fingerprint: string; created_objects_json: string }>(
    "SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?", [version],
  );
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
    ledger.created_objects_json !== objects || !["failed", "applying"].includes(ledger.status))) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "Android 最低可用版本迁移账本不匹配");
  }
  const targets: Array<{ table: SchemaTable; hasColumn: boolean }> = [];
  for (const name of tableNames) {
    const table = tables.find((item) => item.name === name);
    const columns = await client.query<{ name: string }>(
      "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name],
    );
    const hasColumn = columns.some((item) => item.name === column.name);
    if (!table || !columns.length || (!ledger && hasColumn)) {
      throw new DatabaseError("DB_SCHEMA_CONFLICT", "版本发布表结构异常：" + name);
    }
    targets.push({ table, hasColumn });
  }
  if (ledger) {
    await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  } else {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [version, fingerprint, "applying", task, objects, Date.now()],
    );
  }
  try {
    for (const { table, hasColumn } of targets) {
      if (!hasColumn) await client.execute("ALTER TABLE `" + table.name + "` ADD COLUMN `min_supported_version` VARCHAR(100) NULL");
      await validate(client, table.name, table.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), version]);
  } catch (error) {
    const code = error instanceof DatabaseError ? error.code : "DB_SCHEMA_MIGRATION_FAILED";
    await client.execute("UPDATE schema_migrations SET status='failed',error_code=? WHERE version=?", [code, version]).catch(() => undefined);
    throw error;
  }
}
