import { DatabaseError, type DbClient } from "../core/types";
import { musicLinkCacheTable } from "./mysql/musicLinkCache";
import { musicLinkCacheStatsTable } from "./mysql/musicLinkCacheStats";
import { musicDownloadPlansTable } from "./mysql/musicDownloadPlans";
import type { SchemaTable } from "./types";

export async function upgradeMysqlMusicLinkSchema(
  client: DbClient,
  version: 13 | 14 | 15,
  fingerprint: string,
  validate: (client: DbClient, name: string, ddl: string) => Promise<void>,
): Promise<void> {
  const table: SchemaTable = version === 13 ? musicLinkCacheTable : version === 14 ? musicLinkCacheStatsTable : musicDownloadPlansTable;
  const task = version === 13 ? "upgrade-v13-music-link-cache" : version === 14 ? "upgrade-v14-music-link-cache-stats" : "upgrade-v15-music-download-plans";
  const previous = await client.queryOne("SELECT version FROM schema_migrations WHERE version=? AND status='applied'", [version - 1]);
  const ledger = await client.queryOne<{ task_id: string; fingerprint: string; status: string; created_objects_json: string }>(
    "SELECT task_id,fingerprint,status,created_objects_json FROM schema_migrations WHERE version=?", [version],
  );
  const name = table.name;
  const objects = JSON.stringify([name]);
  if (!previous || (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint ||
      !["failed", "applying"].includes(ledger.status) || ledger.created_objects_json !== objects))) {
    throw new DatabaseError("DB_SCHEMA_NOT_READY", `v${version} 账本不属于可续迁的取链缓存任务`);
  }
  const exists = await client.queryOne(
    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name],
  );
  if (exists && !ledger) throw new DatabaseError("DB_SCHEMA_CONFLICT", `${name} 未登记在 v${version} 任务`);
  if (ledger) {
    await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  } else {
    await client.execute(
      "INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)",
      [version, fingerprint, "applying", task, objects, Date.now()],
    );
  }
  try {
    if (!exists) await client.execute(table.createSql);
    await validate(client, name, table.createSql);
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(), version]);
  } catch (error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(() => {});
    throw error;
  }
}
