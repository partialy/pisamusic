import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";

const KEY = "internal.cloudMusic.publicCacheRevision";

export async function readCloudMusicCacheRevision(): Promise<string> {
  const row = await getAppDb().queryOne<{ value_json: string }>(
    "SELECT value_json FROM runtime_configs WHERE `key` = ?", [KEY],
  );
  return row?.value_json ?? "initial";
}

/** 公开数据版本与曲目变更一起提交，所有实例读取同一版本。 */
export async function bumpCloudMusicCacheRevision(tx: DbTransaction): Promise<void> {
  const insert = "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES (?,?,?,?)";
  const upsert = tx.dialect === "mysql"
    ? " ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)"
    : " ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at";
  await tx.execute(insert + upsert, [KEY, "网盘公开缓存版本", JSON.stringify(randomUUID()), Date.now()]);
}
