import { createHash } from "node:crypto";
import { getMusicQualityDefaults } from "../../config/musicQualityCatalog";
import type { DbTransaction } from "../core/types";
import { isMusicServiceBaseUrl, parseMusicServiceEnabledSources, type MusicServiceConfig } from "../../config/musicServiceConfig";
import {
  effectiveMusicSources, MUSIC_SOURCE_CAPABILITIES, normalizeMusicSources, normalizeMusicMediaHost, restoreMusicSourceDefaults, type MusicSourcesConfig,
} from "../../config/musicSources";

const KEY = "bootstrap.musicSources";
export const MUSIC_SERVICE_SOURCES_KEY = "bootstrap.musicService.enabledSources";

export async function readMusicServiceConfig(db: DbTransaction, baseUrl: string | undefined): Promise<MusicServiceConfig> {
  if (!baseUrl || !isMusicServiceBaseUrl(baseUrl)) return { enabledSources: [] };
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key` = ?", [MUSIC_SERVICE_SOURCES_KEY]);
  try {
    return { enabledSources: row ? parseMusicServiceEnabledSources(JSON.parse(row.value_json)) ?? [] : [] };
  } catch {
    return { enabledSources: [] };
  }
}

export async function readStoredMusicSources(db: DbTransaction): Promise<MusicSourcesConfig | undefined> {
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key` = ?", [KEY]);
  return row ? restoreMusicSourceDefaults(JSON.parse(row.value_json) as MusicSourcesConfig) : undefined;
}

export async function writeMusicSources(db: DbTransaction, config: MusicSourcesConfig): Promise<void> {
  await db.execute(
    db.dialect === "mysql"
      ? "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE value_json = VALUES(value_json), updated_at = VALUES(updated_at)"
      : "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?) ON CONFLICT(`key`) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at",
    [KEY, "音源配置", JSON.stringify(config), Date.now()],
  );
}

/** 一次性补齐旧部署的内部取链配置，已写入的显式值优先。 */
export async function migrateMusicLinkEnvironment(db: DbTransaction, fallback: MusicSourcesConfig): Promise<void> {
  if (db.dialect === "mysql") await db.queryOne("SELECT id FROM app_settings WHERE id = 1 FOR UPDATE");
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key` = ?", [KEY]);
  const raw = row ? JSON.parse(row.value_json) as MusicSourcesConfig : undefined;
  const oldPolicy = raw?.linkCache;
  if (raw && oldPolicy?.kgPersistence !== undefined && oldPolicy.kgDfid !== undefined && oldPolicy.mediaHosts !== undefined) return;
  const config = restoreMusicSourceDefaults(raw ?? fallback);
  const dfid = process.env.MUSIC_LINK_KG_DFID?.trim() ?? "";
  const hosts = (process.env.MUSIC_LINK_MEDIA_HOSTS ?? "").split(",").filter(value => value.trim());
  const validHosts = hosts.map(normalizeMusicMediaHost).filter((value): value is string => !!value);
  const validDfid = !dfid || /^[a-zA-Z0-9_-]{1,64}$/.test(dfid);
  if (!validDfid || validHosts.length !== hosts.length) console.warn("[music-link] 忽略无效旧取链配置");
  config.linkCache = {
    ...config.linkCache!,
    kgPersistence: oldPolicy?.kgPersistence ?? (process.env.MUSIC_LINK_KG_PERSISTENCE !== "0"),
    kgDfid: oldPolicy?.kgDfid ?? (validDfid ? dfid : ""),
    mediaHosts: oldPolicy?.mediaHosts ?? [...new Set(validHosts)].slice(0, 100),
  };
  await writeMusicSources(db, config);
}

export function describeMusicSources(config: MusicSourcesConfig) {
  const revision = createHash("sha256").update(JSON.stringify(config, (_key, value) => value && typeof value === "object" && !Array.isArray(value) ? Object.fromEntries(Object.keys(value).sort().map(key => [key, value[key]])) : value)).digest("hex");
  return {
    config, revision, supported: MUSIC_SOURCE_CAPABILITIES,
    qualityDefaults: getMusicQualityDefaults(config.qualityOverrides), effective: effectiveMusicSources(config),
  };
}

export class MusicSourcesConflictError extends Error {}

export async function saveMusicSources(
  db: DbTransaction, input: unknown, revision: unknown, previous: MusicSourcesConfig, trustedEndpoints: string[],
) {
  if (revision !== describeMusicSources(previous).revision) {
    throw new MusicSourcesConflictError("音源配置已更新，请重新加载");
  }
  const config = normalizeMusicSources(input, previous, trustedEndpoints);
  await writeMusicSources(db, config);
  return describeMusicSources(config);
}
