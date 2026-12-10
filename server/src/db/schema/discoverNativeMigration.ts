import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import { discoverNativeTables } from "./mysql/discoverNative";
import type { SchemaTable } from "./types";

export const DISCOVER_NATIVE_SCHEMA_VERSION = 30;
const TASK_ID = "upgrade-v30-discover-native";

/** MySQL v29 -> v30：增量创建发现页原生配置与图片上传会话表并登记账本，支持幂等续迁。 */
export async function upgradeMysqlDiscoverNative(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
): Promise<void> {
  return upgradeMysqlTables(client, fingerprint, validate, DISCOVER_NATIVE_SCHEMA_VERSION, TASK_ID, discoverNativeTables);
}

export async function upgradeMysqlTables(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
  version: number,
  taskId: string,
  tables: readonly SchemaTable[],
  migrate?: (tx: DbTransaction) => Promise<void>,
): Promise<void> {
  const previous = await client.queryOne<{ status: string }>(
    "SELECT status FROM schema_migrations WHERE version=?", [version - 1],
  );
  if (previous?.status !== "applied") {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", `表结构升级要求已完成 v${version - 1} Schema`);
  }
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
    (ledger.task_id !== taskId ||
      ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status))
  ) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", `v${version} 账本不属于可续迁的表结构升级任务`);
  }
  const created: string[] = ledger ? JSON.parse(ledger.created_objects_json) : [];
  const allowed = tables.map((t) => t.name);
  if (!Array.isArray(created) || created.some((n) => !allowed.includes(n))) {
    throw new DatabaseError("DB_SCHEMA_CONFLICT", `v${version} 账本对象无效`);
  }
  if (!ledger) {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [version, fingerprint, "applying", taskId, "[]", Date.now()],
    );
  } else {
    await client.execute(
      "UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?",
      [version],
    );
  }
  const record = async (name: string) => {
    if (!created.includes(name)) {
      created.push(name);
      await client.execute("UPDATE schema_migrations SET created_objects_json=? WHERE version=?", [
        JSON.stringify(created),
        version,
      ]);
    }
  };
  try {
    for (const table of tables) {
      const exists = await client.queryOne(
        "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",
        [table.name],
      );
      if (exists && !created.includes(table.name)) {
        throw new DatabaseError("DB_SCHEMA_CONFLICT", `表 ${table.name} 未登记在本任务`);
      }
      await record(table.name);
      if (!exists) await client.execute(table.createSql);
      await validate(client, table.name, table.createSql);
    }
    const apply = async (tx: DbTransaction) => {
      if (migrate) await migrate(tx);
      await tx.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(),version]);
    };
    if (migrate) await client.transaction(apply); else await apply(client);
  } catch (error) {
    await client
      .execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [
        version,
      ])
      .catch(() => undefined);
    throw error;
  }
}
