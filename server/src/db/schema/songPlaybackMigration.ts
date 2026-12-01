import { DatabaseError, type DbClient } from "../core/types";
import { songPlaybackTables, songPlaybackTableNames } from "./mysql/songPlayback";
const VERSION = 20;
const TASK = "upgrade-v20-song-playback";

export async function upgradeMysqlSongPlayback(client: DbClient, fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>): Promise<void> {
  const previous = await client.queryOne("SELECT version FROM schema_migrations WHERE version=? AND status='applied'", [VERSION - 1]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [VERSION]);
  const objects = JSON.stringify(songPlaybackTableNames);
  if (!previous || (ledger && (ledger.task_id !== TASK || ledger.fingerprint !== fingerprint ||
    !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects))) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", "v20 账本不属于可续迁的游客播放配额升级");
  }
  const existing = new Set<string>();
  for (const name of songPlaybackTableNames) {
    if (await client.queryOne("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name])) {
      if (!ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", name + " 未登记在 v20 任务");
      existing.add(name);
    }
  }
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [VERSION]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)", [VERSION, fingerprint, "applying", TASK, objects, Date.now()]);
  try {
    for (const table of songPlaybackTables) {
      if (!existing.has(table.name)) await client.execute(table.createSql);
      await validate(client, table.name, table.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), VERSION]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [VERSION]).catch(() => {});
    throw error;
  }
}
