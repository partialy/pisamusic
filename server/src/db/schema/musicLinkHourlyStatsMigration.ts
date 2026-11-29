import { DatabaseError, type DbClient } from "../core/types";
import { musicLinkCacheStatsHourlyTable } from "./mysql/musicLinkCacheStatsHourly";

const VERSION = 17;
const TASK = "upgrade-v17-music-link-cache-hourly-stats";

/**
 * v16 → v17：新增取链缓存按小时聚合统计表。
 * 仅认领与本任务一致的账本，失败保留已创建对象，交由人工确认。
 */
export async function upgradeMysqlMusicLinkHourlyStats(
  client: DbClient,
  fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
): Promise<void> {
  const name = musicLinkCacheStatsHourlyTable.name;
  const previous = await client.queryOne("SELECT version FROM schema_migrations WHERE version=? AND status='applied'", [VERSION - 1]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [VERSION],
  );
  const objects = JSON.stringify([name]);
  if (!previous || (ledger && (ledger.task_id !== TASK || ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects))) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", `v${VERSION} 账本不属于可续迁的取链缓存小时统计任务`);
  }
  const exists = await client.queryOne(
    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name],
  );
  if (exists && !ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", `${name} 未登记在 v${VERSION} 任务`);
  if (ledger) {
    await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [VERSION]);
  } else {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [VERSION, fingerprint, "applying", TASK, objects, Date.now()],
    );
  }
  try {
    if (!exists) await client.execute(musicLinkCacheStatsHourlyTable.createSql);
    await validate(client, name, musicLinkCacheStatsHourlyTable.createSql);
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), VERSION]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [VERSION]).catch(() => {});
    throw error;
  }
}
