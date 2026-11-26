import { migrateMusicSources } from "../config/musicSources";
import { getAppDb } from "../db/appDb";
import type { DbTransaction } from "../db/core/types";
import { describeMusicSources, readStoredMusicSources, saveMusicSources } from "../db/system/musicSourcesStore";
import { readAppConfigWithDb } from "../db/system/systemConfigStore";

async function load(db: DbTransaction) {
  const { bootstrap } = await readAppConfigWithDb(db);
  const config = await readStoredMusicSources(db) ?? migrateMusicSources(bootstrap.endpoints, bootstrap.musicService);
  // 仅既有通用网关配置及显式信任列表可授权新增签名目标。
  const trustedEndpoints = ["auth", "music", "stream", "account"].map(key => bootstrap.endpoints[key] ?? "");
  return { config, trustedEndpoints };
}

export function getAdminMusicSources() {
  return getAppDb().transaction(async db => describeMusicSources((await load(db)).config));
}

export function updateAdminMusicSources(config: unknown, revision: unknown) {
  return getAppDb().transaction(async db => {
    if (db.dialect === "mysql") await db.queryOne("SELECT id FROM app_settings WHERE id = 1 FOR UPDATE");
    const previous = await load(db);
    return saveMusicSources(db, config, revision, previous.config, previous.trustedEndpoints);
  });
}
