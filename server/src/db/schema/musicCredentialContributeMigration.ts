import { DatabaseError, type DbClient } from "../core/types";
import { musicCredentialTables } from "./mysql/musicCredentials";

const VERSION = 24;
const TASK_ID = "upgrade-v24-music-credential-contribute";

type ContributeColumn = {
  name: string;
  mysqlType: string;
  sqliteType: string;
  nullable: boolean;
  mysqlSql: string;
};

const CONTRIBUTE_COLUMNS: readonly ContributeColumn[] = [
  {
    name: "submitted_by_user_id",
    mysqlType: "varchar(64)",
    sqliteType: "TEXT",
    nullable: true,
    mysqlSql: "ALTER TABLE `music_source_credentials` ADD COLUMN `submitted_by_user_id` VARCHAR(64) NULL",
  },
  {
    name: "account_fingerprint",
    mysqlType: "varchar(64)",
    sqliteType: "TEXT",
    nullable: true,
    mysqlSql: "ALTER TABLE `music_source_credentials` ADD COLUMN `account_fingerprint` VARCHAR(64) NULL",
  },
];

const CONTRIBUTE_INDEXES = [
  {
    name: "idx_music_credential_fingerprint",
    mysqlSql: "ALTER TABLE `music_source_credentials` ADD KEY `idx_music_credential_fingerprint` (`source`, `account_fingerprint`)",
  },
] as const;

function normalizeColumnType(type: string): string {
  return type
    .toLowerCase()
    .replace(/\b(bigint|int|integer|tinyint|smallint|mediumint)\(\d+\)/g, "$1")
    .replace(/\binteger\b/g, "int")
    .trim();
}

export async function upgradeSqliteMusicCredentialsV24(client: DbClient): Promise<void> {
  const table = await client.queryOne<{ name: string }>(
    "SELECT name FROM sqlite_master WHERE type='table' AND name='music_source_credentials'",
  );
  if (!table) return;
  const columns = await client.query<{ name: string }>("PRAGMA table_info(music_source_credentials)");
  const existing = new Set(columns.map(column => column.name));
  for (const column of CONTRIBUTE_COLUMNS) {
    if (!existing.has(column.name)) {
      await client.execute(`ALTER TABLE music_source_credentials ADD COLUMN ${column.name} ${column.sqliteType}`);
    }
  }
  await client.execute(
    "CREATE INDEX IF NOT EXISTS idx_music_credential_fingerprint ON music_source_credentials(source, account_fingerprint)",
  );
}

/**
 * MySQL v23 -> v24：为 music_source_credentials 补充投稿人 ID 与账号指纹列及索引。
 */
export async function upgradeMysqlMusicCredentialsV24(
  client: DbClient,
  fingerprint: string,
  validateTable: (client: DbClient, name: string, ddl: string) => Promise<void>,
): Promise<void> {
  const previous = await client.queryOne<{ status: string }>(
    "SELECT status FROM schema_migrations WHERE version=23",
  );
  if (previous?.status !== "applied") {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "音源凭据投稿升级要求已完成 v23 Schema");
  }
  const ledger = await client.queryOne<{
    status: string;
    task_id: string;
    fingerprint: string;
    created_objects_json: string;
  }>("SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?", [VERSION]);
  if (
    ledger &&
    (ledger.task_id !== TASK_ID ||
      ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status))
  ) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", `v${VERSION} 账本不属于可续迁的音源凭据投稿任务`);
  }
  const steps: string[] = ledger ? JSON.parse(ledger.created_objects_json) : [];
  const allowed = [
    ...CONTRIBUTE_COLUMNS.map(column => `music_source_credentials.${column.name}`),
    ...CONTRIBUTE_INDEXES.map(index => `music_source_credentials.${index.name}`),
  ];
  if (!Array.isArray(steps) || steps.some(step => !allowed.includes(step))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", `v${VERSION} 账本对象无效`);
  }
  if (!ledger) {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [VERSION, fingerprint, "applying", TASK_ID, "[]", Date.now()],
    );
  } else {
    await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [VERSION]);
  }
  const record = async (step: string) => {
    if (steps.includes(step)) return;
    steps.push(step);
    await client.execute("UPDATE schema_migrations SET created_objects_json=? WHERE version=?", [
      JSON.stringify(steps),
      VERSION,
    ]);
  };

  try {
    for (const column of CONTRIBUTE_COLUMNS) {
      await record(`music_source_credentials.${column.name}`);
      const existing = await client.queryOne<{ type: string; nullable: string }>(
        `SELECT COLUMN_TYPE AS type, IS_NULLABLE AS nullable
         FROM INFORMATION_SCHEMA.COLUMNS
         WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='music_source_credentials' AND COLUMN_NAME=?`,
        [column.name],
      );
      if (!existing) {
        await client.execute(column.mysqlSql);
        continue;
      }
      if (
        normalizeColumnType(existing.type) !== column.mysqlType ||
        (existing.nullable === "YES") !== column.nullable
      ) {
        throw new DatabaseError("DB_SCHEMA_CONFLICT", `music_source_credentials.${column.name} 与 v${VERSION} 定义冲突`);
      }
    }
    for (const index of CONTRIBUTE_INDEXES) {
      await record(`music_source_credentials.${index.name}`);
      const existing = await client.queryOne(
        "SELECT INDEX_NAME FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='music_source_credentials' AND INDEX_NAME=?",
        [index.name],
      );
      if (!existing) await client.execute(index.mysqlSql);
    }
    await validateTable(
      client,
      "music_source_credentials",
      musicCredentialTables.find(table => table.name === "music_source_credentials")!.createSql,
    );
    await client.execute(
      "UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?",
      [Date.now(), VERSION],
    );
  } catch (error) {
    await client
      .execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [VERSION])
      .catch(() => undefined);
    throw error;
  }
}
