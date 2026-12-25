import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaColumn, SchemaTable } from "./types";

export const updateHistoryV55ExtraCols: readonly SchemaColumn[] = [
  { name: "skip_button_text", type: "VARCHAR(64)", nullable: true, sqliteType: "TEXT" },
  { name: "skip_button_color", type: "VARCHAR(32)", nullable: true, sqliteType: "TEXT" },
  { name: "update_button_text", type: "VARCHAR(64)", nullable: true, sqliteType: "TEXT" },
  { name: "update_button_color", type: "VARCHAR(32)", nullable: true, sqliteType: "TEXT" },
  { name: "backup_button_text", type: "VARCHAR(64)", nullable: true, sqliteType: "TEXT" },
  { name: "backup_button_color", type: "VARCHAR(32)", nullable: true, sqliteType: "TEXT" },
];

export function withUpdateHistoryV55Columns(table: SchemaTable): SchemaTable {
  if (table.name !== "update_history") return table;
  const existingNames = new Set(table.columns.map((c) => c.name));
  const extra = updateHistoryV55ExtraCols.filter((c) => !existingNames.has(c.name));
  if (!extra.length) return table;
  const extraSql = extra.map((c) => `  \`${c.name}\` ${c.type} NULL,`).join("\n");
  return {
    ...table,
    columns: [...table.columns, ...extra],
    createSql: table.createSql.replace(
      /\n  PRIMARY KEY \(`id`\)/,
      `\n${extraSql}\n  PRIMARY KEY (\`id\`)`,
    ),
  };
}

function sqliteAddColSql(table: string, col: SchemaColumn): string {
  return `ALTER TABLE ${table} ADD COLUMN ${col.name} ${col.sqliteType ?? "TEXT"}`;
}

function mysqlColDdl(col: SchemaColumn): string {
  return `\`${col.name}\` ${col.type} ${col.nullable ? "NULL" : "NOT NULL"}`;
}

export async function upgradeSqliteUpdateHistoryV55(tx: DbTransaction): Promise<void> {
  const existing = new Set(
    (await tx.query<{ name: string }>("PRAGMA table_info(update_history)")).map((row) => row.name),
  );
  if (!existing.size) return;
  for (const col of updateHistoryV55ExtraCols) {
    if (!existing.has(col.name)) {
      await tx.execute(sqliteAddColSql("update_history", col));
    }
  }
}

export async function upgradeMysqlUpdateHistoryV55(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, sql: string) => Promise<void>,
  expectedTable: SchemaTable,
): Promise<void> {
  const version = 55;
  const task = "upgrade-v55-update-button-style";
  const objects = JSON.stringify(["update_history"]);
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
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "更新弹窗按钮样式迁移账本不匹配");
  }

  const existing = new Set(
    (
      await client.query<{ name: string }>(
        "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='update_history'",
      )
    ).map((row) => row.name),
  );
  if (!existing.size || (!ledger && updateHistoryV55ExtraCols.some((col) => existing.has(col.name)))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", "更新历史表结构异常：update_history");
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
    const missing = updateHistoryV55ExtraCols.filter((col) => !existing.has(col.name));
    if (missing.length) {
      await client.execute(
        `ALTER TABLE \`update_history\` ${missing.map((col) => `ADD COLUMN ${mysqlColDdl(col)}`).join(", ")}`,
      );
    }
    await validate(client, expectedTable.name, expectedTable.createSql);
    await client.execute(
      "UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?",
      [Date.now(), version],
    );
  } catch (error) {
    const code = error instanceof DatabaseError ? error.code : "DB_SCHEMA_MIGRATION_FAILED";
    await client
      .execute("UPDATE schema_migrations SET status='failed',error_code=? WHERE version=?", [
        code,
        version,
      ])
      .catch(() => undefined);
    throw error;
  }
}
