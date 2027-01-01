import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaColumn, SchemaTable } from "./types";

export const userPermissionV58ExtraCols: readonly SchemaColumn[] = [
  { name: "play_mode", type: "VARCHAR(16)", nullable: false, sqliteType: "TEXT", default: "'inherit'" },
  { name: "module_modes_json", type: "TEXT", nullable: false, sqliteType: "TEXT", default: "'{}'" },
];

export function withUserPermissionV58Columns(table: SchemaTable): SchemaTable {
  if (table.name !== "user_permissions") return table;
  const existingNames = new Set(table.columns.map((c) => c.name));
  const extra = userPermissionV58ExtraCols.filter((c) => !existingNames.has(c.name));
  if (!extra.length) return table;
  const extraSql = extra
    .map((c) =>
      c.type === "TEXT"
        ? `  \`${c.name}\` ${c.type} NOT NULL,`
        : `  \`${c.name}\` ${c.type} NOT NULL DEFAULT ${c.default},`,
    )
    .join("\n");
  return {
    ...table,
    columns: [...table.columns, ...extra],
    createSql: table.createSql.replace(
      /\n  PRIMARY KEY \(`user_id`\)/,
      `\n${extraSql}\n  PRIMARY KEY (\`user_id\`)`,
    ),
  };
}

function sqliteAddColSql(table: string, col: SchemaColumn): string {
  return `ALTER TABLE ${table} ADD COLUMN ${col.name} ${col.sqliteType ?? "TEXT"} NOT NULL DEFAULT ${col.default ?? "''"}`;
}

export async function upgradeSqliteUserPermissionV58(tx: DbTransaction): Promise<void> {
  const existing = new Set(
    (await tx.query<{ name: string }>("PRAGMA table_info(user_permissions)")).map((row) => row.name),
  );
  if (!existing.size) return;
  for (const col of userPermissionV58ExtraCols) {
    if (!existing.has(col.name)) {
      await tx.execute(sqliteAddColSql("user_permissions", col));
    }
  }
}

export async function upgradeMysqlUserPermissionV58(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, sql: string) => Promise<void>,
  expectedTable: SchemaTable,
): Promise<void> {
  const version = 58;
  const task = "upgrade-v58-user-permissions-center";
  const objects = JSON.stringify(["user_permissions"]);
  const ledger = await client.queryOne<{
    status: string;
    task_id: string;
    fingerprint: string;
    created_objects_json: string;
  }>("SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (
    ledger &&
    (ledger.task_id !== task ||
      ledger.fingerprint !== fingerprint ||
      ledger.created_objects_json !== objects ||
      !["failed", "applying"].includes(ledger.status))
  ) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "用户权限中心迁移账本不匹配");
  }

  const existing = new Map(
    (
      await client.query<{ name: string; nullable: string }>(
        "SELECT COLUMN_NAME AS name, IS_NULLABLE AS nullable FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='user_permissions'",
      )
    ).map((row) => [row.name, row.nullable] as const),
  );
  if (!existing.size || (!ledger && userPermissionV58ExtraCols.some((col) => existing.has(col.name)))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", "用户权限表结构异常：user_permissions");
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
    if (!existing.has("play_mode")) {
      await client.execute(
        "ALTER TABLE `user_permissions` ADD COLUMN `play_mode` VARCHAR(16) NOT NULL DEFAULT 'inherit'",
      );
    }
    if (!existing.has("module_modes_json")) {
      await client.execute("ALTER TABLE `user_permissions` ADD COLUMN `module_modes_json` TEXT NULL");
    }
    // MySQL 5.7 的 DDL 独立提交，重试时继续完成已建可空列的回填和收紧。
    if (existing.get("module_modes_json") !== "NO") {
      await client.execute("UPDATE `user_permissions` SET `module_modes_json` = '{}' WHERE `module_modes_json` IS NULL");
      await client.execute("ALTER TABLE `user_permissions` MODIFY COLUMN `module_modes_json` TEXT NOT NULL");
    }
    await validate(client, expectedTable.name, expectedTable.createSql);
    await client.execute(
      "UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?",
      [Date.now(), version],
    );
  } catch (error) {
    const code = error instanceof DatabaseError ? error.code : "DB_SCHEMA_MIGRATION_FAILED";
    await client
      .execute("UPDATE schema_migrations SET status='failed',error_code=? WHERE version=?", [code, version])
      .catch(() => undefined);
    throw error;
  }
}
