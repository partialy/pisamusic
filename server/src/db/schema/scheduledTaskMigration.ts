import { DatabaseError, type DbClient } from "../core/types";
import { scheduledTaskTables, scheduledTaskTableNames } from "./mysql/scheduledTasks";
const VERSION = 19;
const TASK = "upgrade-v19-scheduled-tasks";

export async function upgradeMysqlScheduledTasks(client: DbClient, fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>): Promise<void> {
  const previous = await client.queryOne("SELECT version FROM schema_migrations WHERE version=? AND status='applied'", [VERSION - 1]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [VERSION]);
  const objects = JSON.stringify(scheduledTaskTableNames);
  if (!previous || (ledger && (ledger.task_id !== TASK || ledger.fingerprint !== fingerprint ||
    !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects))) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "v19 账本不属于可续迁的定时任务升级");
  }
  const existing = new Set<string>();
  for (const name of scheduledTaskTableNames) {
    if (await client.queryOne("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name])) {
      if (!ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", name + " 未登记在 v19 任务");
      existing.add(name);
    }
  }
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [VERSION]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)", [VERSION, fingerprint, "applying", TASK, objects, Date.now()]);
  try {
    for (const table of scheduledTaskTables) {
      if (!existing.has(table.name)) await client.execute(table.createSql);
      await validate(client, table.name, table.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), VERSION]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [VERSION]).catch(() => {});
    throw error;
  }
}
