import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaTable } from "./types";

export const userProfileV29SchemaVersion = 29;

const columns = [
  { name: "username_change_day", type: "VARCHAR(10)", sqliteType: "TEXT", nullable: true },
  { name: "username_change_count", type: "BIGINT", sqliteType: "INTEGER", nullable: false, default: "0" },
] as const;

const generatedColumn = {
  name: "username_lower",
  type: "VARCHAR(191)",
  nullable: true,
  generated: true,
} as const;

const mysqlDdl = columns.map(column =>
  "`" + column.name + "` " + column.type +
  (column.nullable ? " NULL" : " NOT NULL") +
  ("default" in column ? " DEFAULT " + column.default : ""),
);

const mysqlGeneratedDdl =
  "`username_lower` VARCHAR(191) GENERATED ALWAYS AS (CASE WHEN `username` IS NOT NULL AND `username` <> '' THEN LOWER(`username`) ELSE NULL END) STORED";

const mysqlUniqueIndexDdl = "UNIQUE KEY `ux_users_username_lower` (`username_lower`)";

export function withUserProfileV29Columns(table: SchemaTable): SchemaTable {
  const withCols = table.createSql.replace(
    /,\n  PRIMARY KEY/,
    ",\n  " + mysqlDdl.join(",\n  ") + ",\n  PRIMARY KEY",
  );
  const withGenerated = withCols.replace(
    /\n\) ENGINE=InnoDB/,
    ",\n  " + mysqlGeneratedDdl + ",\n  " + mysqlUniqueIndexDdl + "\n) ENGINE=InnoDB",
  );
  return {
    ...table,
    columns: [...table.columns, ...columns, generatedColumn],
    createSql: withGenerated,
  };
}

export async function upgradeSqliteUserProfileV29(tx: DbTransaction): Promise<void> {
  const existing = new Set((await tx.query<{ name: string }>("PRAGMA table_info(users)")).map(row => row.name));
  if (!existing.size) return;

  const duplicates = await tx.query<{ lower_name: string }>(
    "SELECT LOWER(username) AS lower_name FROM users WHERE username IS NOT NULL AND username <> '' GROUP BY LOWER(username) HAVING COUNT(*) > 1 LIMIT 1",
  );
  if (duplicates.length) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", `存在仅大小写不同的重复登录名 (${duplicates[0]!.lower_name})，请先处理冲突后再升级`);
  }

  for (const column of columns) {
    if (existing.has(column.name)) continue;
    const declaration = "default" in column ? " NOT NULL DEFAULT " + column.default : "";
    await tx.execute("ALTER TABLE users ADD COLUMN " + column.name + " " + column.sqliteType + declaration);
  }

  await tx.execute("CREATE UNIQUE INDEX IF NOT EXISTS ux_users_username_lower ON users (LOWER(username))");
  if (existing.has("display_name")) {
    await tx.execute("UPDATE users SET display_name = substr(username, 1, 32) WHERE display_name IS NULL OR TRIM(display_name) = ''");
  }
}

export async function upgradeMysqlUserProfileV29(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
  table: SchemaTable,
): Promise<void> {
  const version = userProfileV29SchemaVersion;
  const task = "upgrade-v29-user-profile";
  const objects = JSON.stringify(["users"]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?",
    [version],
  );
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
    !["applying", "failed"].includes(ledger.status) || ledger.created_objects_json !== objects)) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "用户登录名与昵称分离升级账本不匹配");
  }
  const existing = new Set((await client.query<{ name: string }>(
    "SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users'",
  )).map(row => row.name));
  const checkCols = [...columns.map(c => c.name), generatedColumn.name];
  if (!ledger && checkCols.some(col => existing.has(col))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", "用户登录名与昵称分离字段已存在但未登记升级");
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
    const duplicates = await client.query<{ lower_name: string }>(
      "SELECT LOWER(username) AS lower_name FROM users WHERE username IS NOT NULL AND username <> '' GROUP BY LOWER(username) HAVING COUNT(*) > 1 LIMIT 1",
    );
    if (duplicates.length) {
      throw new DatabaseError("DB_SCHEMA_CONFLICT", `存在仅大小写不同的重复登录名 (${duplicates[0]!.lower_name})，请先处理冲突后再升级`);
    }

    const alterClauses: string[] = [];
    mysqlDdl.forEach((ddl, index) => {
      if (!existing.has(columns[index]!.name)) alterClauses.push("ADD COLUMN " + ddl);
    });
    if (!existing.has(generatedColumn.name)) {
      alterClauses.push("ADD COLUMN " + mysqlGeneratedDdl);
    }
    const existingIndex = await client.queryOne<{ name: string }>(
      "SELECT INDEX_NAME AS name FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='users' AND INDEX_NAME='ux_users_username_lower'",
    );
    if (!existingIndex) {
      alterClauses.push("ADD " + mysqlUniqueIndexDdl);
    }
    if (alterClauses.length) {
      await client.execute("ALTER TABLE users " + alterClauses.join(", "));
    }
    if (existing.has("display_name")) {
      await client.execute("UPDATE users SET display_name = LEFT(username, 32) WHERE display_name IS NULL OR TRIM(display_name) = ''");
    }
    await validate(client, table.name, table.createSql);
    await client.execute(
      "UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?",
      [Date.now(), version],
    );
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => undefined);
    throw error;
  }
}
