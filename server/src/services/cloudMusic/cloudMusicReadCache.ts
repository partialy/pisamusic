import { createHash } from "node:crypto";
import { readCloudMusicCacheRevision } from "../../db/cloudMusicCacheRevision";
import { combineMusicLinkRequests, readSharedCacheValue, writeSharedCacheValue } from "../musicLinks/cache";

const MAX_ENTRIES = 192;
const MAX_BYTES = 256 * 1024;
const METADATA_TTL_MS = 5 * 60_000;
const KRC_TTL_MS = 60 * 60_000;
const local = new Map<string, { json: string; expiresAt: number }>();

async function cacheCloudRead<T>(parts: unknown[], ttlMs: number, load: () => Promise<T>): Promise<T> {
  const key = "pisa:cloud-public:v1:" + createHash("sha256").update(JSON.stringify(parts)).digest("hex");
  return combineMusicLinkRequests(key, async () => {
    const remote = await readSharedCacheValue(key);
    const cachedLocally = local.get(key);
    const encoded = remote ?? (cachedLocally && cachedLocally.expiresAt > Date.now() ? cachedLocally.json : undefined);
    if (encoded !== undefined) {
      try {
        const { value } = JSON.parse(encoded) as { value: T };
        if (value !== undefined) return value;
      } catch {
        // 缓存损坏时重新读取源数据。
      }
    }
    const value = await load();
    const json = JSON.stringify({ value });
    if (Buffer.byteLength(json) <= MAX_BYTES) {
      local.delete(key);
      if (local.size >= MAX_ENTRIES) {
        const oldest = local.keys().next().value;
        if (oldest !== undefined) local.delete(oldest);
      }
      local.set(key, { json, expiresAt: Date.now() + ttlMs });
      await writeSharedCacheValue(key, json, ttlMs);
    }
    return value;
  });
}

export async function cacheCloudPublicMetadata<T>(key: unknown[], load: () => Promise<T>): Promise<T> {
  const revision = await readCloudMusicCacheRevision();
  return cacheCloudRead(["metadata", revision, ...key], METADATA_TTL_MS, load);
}

export function cacheCloudPublicKrc(assetVersion: unknown[], load: () => Promise<string>): Promise<string> {
  return cacheCloudRead(["krc", ...assetVersion], KRC_TTL_MS, load);
}
