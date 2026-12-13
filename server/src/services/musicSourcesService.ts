import { migrateMusicSources, musicSourceTrustedEndpoints } from "../config/musicSources";
import { getAppDb } from "../db/appDb";
import type { DbTransaction } from "../db/core/types";
import { describeMusicSources, migrateMusicLinkEnvironment, readStoredMusicSources, saveMusicSources } from "../db/system/musicSourcesStore";
import { readAppConfigWithDb } from "../db/system/systemConfigStore";
import { invalidateAppConfigCache } from "./appConfigCache";
import { configureLocalMusicLinks } from "./musicLinks/cache";
import { bumpKgLiteRuntimeRevision } from "./musicLinks/kgLite";
import { defaultMusicLinkCache } from "../config/musicSources";

async function load(db: DbTransaction) {
  const { bootstrap } = await readAppConfigWithDb(db);
  const config = await readStoredMusicSources(db) ?? migrateMusicSources(bootstrap.endpoints, bootstrap.musicService);
  // 仅既有通用网关配置及显式信任列表可授权新增签名目标。
  const trustedEndpoints = musicSourceTrustedEndpoints(bootstrap.endpoints);
  return { config, trustedEndpoints };
}

export async function migrateMusicLinkConfig(): Promise<void> {
  await getAppDb().transaction(async db => migrateMusicLinkEnvironment(db, (await load(db)).config));
  invalidateAppConfigCache();
}

export function getAdminMusicSources() {
  return getAppDb().transaction(async db => describeMusicSources((await load(db)).config));
}

export async function updateAdminMusicSources(config: unknown, revision: unknown) {
  let kgLiteChanged = false;
  const result = await getAppDb().transaction(async db => {
    if (db.dialect === "mysql") await db.queryOne("SELECT id FROM app_settings WHERE id = 1 FOR UPDATE");
    const previous = await load(db);
    const saved = await saveMusicSources(db, config, revision, previous.config, previous.trustedEndpoints);
    const prevLite = previous.config.sources["kg-lite"];
    const nextLite = saved.config.sources["kg-lite"];
    kgLiteChanged = prevLite.enabled !== nextLite.enabled
      || (prevLite.serviceBaseUrl ?? "") !== (nextLite.serviceBaseUrl ?? "");
    return saved;
  });
  invalidateAppConfigCache();
  if (kgLiteChanged) bumpKgLiteRuntimeRevision();
  configureLocalMusicLinks(result.config.linkCache ?? defaultMusicLinkCache());
  return result;
}
