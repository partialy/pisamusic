import { DatabaseError, type DbClient } from "../core/types";
import { cloudDeletionTable, storageUploadsTable } from "./mysql/storageUploads";
export async function upgradeMysqlStorageUploads(client: DbClient, fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>): Promise<void> {
  const version = 25;
  const task = "upgrade-v25-storage-uploads";
  const tables = [storageUploadsTable, cloudDeletionTable];
  const objects = JSON.stringify(tables.map(table => table.name));
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects)) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "对象存储升级账本不匹配");
  }
  const existing = await Promise.all(tables.map(async table => Boolean(await client.queryOne(
    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [table.name]))));
  if (existing.some(Boolean) && !ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", "对象存储表已存在但未登记升级");
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
    [version, fingerprint, "applying", task, objects, Date.now()]);
  try {
    for (const [index, table] of tables.entries()) {
      if (!existing[index]) await client.execute(table.createSql);
      await validate(client, table.name, table.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), version]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => {});
    throw error;
  }
}
