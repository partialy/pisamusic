import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaColumn, SchemaTable } from "./types";

function table(name: string, fields: Record<string, string>, primaryKey: string[], indexes: Record<string, string[]>,
  defaults: Record<string, string> = {}) {
  const columns = Object.entries(fields).map(([column, type]): SchemaColumn => ({
    name: column, type, nullable: false, sqliteType: type === "BIGINT" ? "INTEGER" : "TEXT",
    ...(defaults[column] !== undefined ? { default: defaults[column] } : {}),
  }));
  const quote = (value: string) => "\x60" + value + "\x60";
  const constraints = (column: SchemaColumn) => " NOT NULL" + (column.default === undefined ? "" : " DEFAULT " + column.default);
  const sqlite = [
    `CREATE TABLE IF NOT EXISTS ${name} (${columns.map(column => `${column.name} ${column.sqliteType}${constraints(column)}`).join(", ")}, PRIMARY KEY (${primaryKey.join(", ")}))`,
    ...Object.entries(indexes).map(([index, parts]) => `CREATE INDEX IF NOT EXISTS ${index} ON ${name} (${parts.join(", ")})`),
  ];
  const mysql: SchemaTable = {
    name, columns, primaryKey, foreignSql: [],
    createSql: `CREATE TABLE ${quote(name)} (\n` + [
      ...columns.map(column => `  ${quote(column.name)} ${column.type}${constraints(column)}`),
      `  PRIMARY KEY (${primaryKey.map(quote).join(", ")})`,
      ...Object.entries(indexes).map(([index, parts]) => `  KEY ${quote(index)} (${parts.map(quote).join(", ")})`),
    ].join(",\n") + "\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC",
  };
  return { sqlite, mysql };
}

const jobs = table("file_migration_jobs", {
  id: "VARCHAR(36)", requested_by: "VARCHAR(191)", created_at: "BIGINT",
}, ["id"], { idx_file_migration_jobs_created: ["created_at"] });

const ITEMS_TABLE = "file_migration_items";
const itemFields = {
  job_id: "VARCHAR(36)", file_id: "VARCHAR(191)", group_id: "VARCHAR(191)",
  source_provider: "VARCHAR(32)", source_bucket: "VARCHAR(128)", target_provider: "VARCHAR(32)", target_bucket: "VARCHAR(128)",
  object_key: "VARCHAR(512)", file_name: "LONGTEXT", mime_type: "VARCHAR(1024)", file_size: "BIGINT",
  source_hash: "VARCHAR(1024)", target_hash: "VARCHAR(1024)", sha256: "VARCHAR(64)",
  state: "VARCHAR(32)", lease_id: "VARCHAR(36)", lease_until: "BIGINT", switched_at: "BIGINT",
  delete_after: "BIGINT", has_old_link: "BIGINT",
};
const auditFields = { source_deleted_at: "BIGINT", source_deleted_by: "VARCHAR(191)" };
const auditDefaults = { source_deleted_at: "0", source_deleted_by: "''" };
const itemKey = ["job_id", "file_id"];
const itemIndexes = {
  idx_file_migration_items_file: ["file_id", "state"],
  idx_file_migration_items_work: ["state", "lease_until"],
  idx_file_migration_items_source: ["source_provider", "source_bucket", "object_key"],
};
const originalItems = table(ITEMS_TABLE, { ...itemFields, error_message: "LONGTEXT" }, itemKey, itemIndexes);
const auditedFields = { ...itemFields, ...auditFields, error_message: "LONGTEXT" };
const auditedItemsV26 = table(ITEMS_TABLE, auditedFields, itemKey, itemIndexes);
const items = table(ITEMS_TABLE, auditedFields, itemKey, itemIndexes, auditDefaults);

export const SQLITE_FILE_MIGRATION_SQL = [...jobs.sqlite, ...items.sqlite].join(";\n") + ";";
export const fileMigrationTables = [jobs.mysql, items.mysql];
export const fileMigrationTableNames = fileMigrationTables.map(entry => entry.name);
export const fileMigrationTablesV26 = [jobs.mysql, originalItems.mysql];
// 开发期间，部分 v26 库在首次启动时就带有审计字段。
export const auditedFileMigrationTablesV26 = [jobs.mysql, auditedItemsV26.mysql];

export async function upgradeSqliteFileMigrationAudit(tx: DbTransaction) {
  const columns = await tx.query<{ name: string }>(`PRAGMA table_info(${ITEMS_TABLE})`);
  if (!columns.length) throw new DatabaseError("DB_SCHEMA_NOT_READY", "文件迁移明细表缺失");
  const existing = new Set(columns.map(column => column.name));
  for (const column of items.mysql.columns) {
    if (column.default !== undefined && !existing.has(column.name)) {
      await tx.execute(`ALTER TABLE ${ITEMS_TABLE} ADD COLUMN ${column.name} ${column.sqliteType} NOT NULL DEFAULT ${column.default}`);
    }
  }
}

export async function upgradeMysqlFileMigrations(
  client: DbClient, fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
  tables = fileMigrationTablesV26,
): Promise<void> {
  const version = 26;
  const task = "upgrade-v26-file-migrations";
  const objects = JSON.stringify(fileMigrationTableNames);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects)) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "文件迁移账本不匹配");
  }
  const existing = await Promise.all(fileMigrationTableNames.map(async (name) => Boolean(await client.queryOne(
    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name]))));
  if (existing.some(Boolean) && !ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", "文件迁移表已存在但未登记升级");
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES (?,?,?,?,?,?)",
    [version, fingerprint, "applying", task, objects, Date.now()]);
  try {
    for (const [index, entry] of tables.entries()) {
      if (!existing[index]) await client.execute(entry.createSql);
      await validate(client, entry.name, entry.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=? WHERE version=?", [Date.now(), version]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => {});
    throw error;
  }
}

export async function upgradeMysqlFileMigrationAudit(
  client: DbClient, fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
) {
  const version = 27;
  const task = "upgrade-v27-file-migration-audit";
  const objects = JSON.stringify([ITEMS_TABLE]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects)) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "文件迁移审计账本不匹配");
  }
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES (?,?,?,?,?,?)",
    [version, fingerprint, "applying", task, objects, Date.now()]);
  try {
    const existing = await client.query<{ name: string; defaultValue: string | null }>(
      "SELECT COLUMN_NAME AS name,COLUMN_DEFAULT AS defaultValue FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",
      [ITEMS_TABLE]);
    for (const column of items.mysql.columns) {
      if (column.default === undefined) continue;
      const previous = existing.find(entry => entry.name === column.name);
      if (!previous) await client.execute(
        `ALTER TABLE ${ITEMS_TABLE} ADD COLUMN ${column.name} ${column.type} NOT NULL DEFAULT ${column.default}`);
      else if (previous.defaultValue === null) await client.execute(
        `ALTER TABLE ${ITEMS_TABLE} ALTER COLUMN ${column.name} SET DEFAULT ${column.default}`);
    }
    await validate(client, ITEMS_TABLE, items.mysql.createSql);
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), version]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => {});
    throw error;
  }
}
