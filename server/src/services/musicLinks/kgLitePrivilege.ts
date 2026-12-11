import { createHash } from "node:crypto";
import { MUSIC_QUALITY_CATALOG, type MusicQualityTier } from "../../config/musicQualityCatalog";
import { getPlaybackQualityPolicy } from "../../config/playbackQualityPolicy";
import { readAppConfig } from "../../db/configStore";
import { requestProxyJson } from "../musicProxy/request";
import { combineMusicLinkRequests } from "./cache";
import {
  buildKgLitePrivilegeTarget, getKgLiteRuntimeRevision, isValidKgLiteHash, onKgLiteRevisionBump,
  resolveKgLiteAllowedTiers, resolveKgLiteDfid, resolveKgLiteServiceBase, sanitizeKgLiteExtra,
} from "./kgLite";
import { MusicLinkError } from "./types";

const PRIVILEGE_CACHE_TTL_MS = 60_000;
const PRIVILEGE_CACHE_MAX = 1000;

export type KgLiteQualityState = "available" | "locked" | "missing" | "unknown";

export type KgLiteQualityItem = {
  key: string;
  value: string;
  label: string;
  rank: number;
  state: KgLiteQualityState;
  exists: boolean;
  obtainable: boolean;
  needVip: boolean;
  requireVipType: string;
  freeListen: boolean;
  rawStatus: number | null;
  failProcess: number | null;
  bitrate?: number;
  extName?: string;
  size?: number;
};

export type KgLiteQualitiesResponse = {
  songId: string;
  qualities: KgLiteQualityItem[];
};

const privilegeCache = new Map<string, { value: KgLiteQualitiesResponse; until: number }>();
onKgLiteRevisionBump(() => { privilegeCache.clear(); });

export function clearKgLitePrivilegeCacheForTests(): void {
  privilegeCache.clear();
}

function recordOf(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}

function finiteNumber(value: unknown): number | null {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

export function mapKgLitePrivilegeResponse(
  hash: string,
  body: unknown,
  catalog: readonly MusicQualityTier[],
  allowedValues: ReadonlySet<string>,
): KgLiteQualitiesResponse {
  const root = recordOf(body);
  if (Number(root.status) !== 1 || Number(root.error_code ?? 0) !== 0) {
    throw new MusicLinkError(502, "酷狗概念版音质权限查询失败");
  }
  const list = Array.isArray(root.quality_vip) ? root.quality_vip.map(recordOf) : [];
  const lower = hash.toLowerCase();
  const matched = list.find(item => String(item.hash ?? "").toLowerCase() === lower) ?? list[0];
  const upstreamQualities = Array.isArray(matched?.qualities) ? matched.qualities.map(recordOf) : [];
  const byValue = new Map<string, Record<string, unknown>>();
  for (const item of upstreamQualities) {
    if (typeof item.quality === "string" && item.quality) byValue.set(item.quality, item);
  }

  const qualities: KgLiteQualityItem[] = catalog.map(tier => {
    const raw = byValue.get(tier.value);
    if (!raw) {
      return {
        key: tier.key,
        value: tier.value,
        label: tier.label,
        rank: tier.rank,
        state: "unknown",
        exists: false,
        obtainable: false,
        needVip: false,
        requireVipType: "",
        freeListen: false,
        rawStatus: null,
        failProcess: null,
      };
    }

    const exists = raw.exists === true;
    const obtainable = raw.obtainable === true;
    const needVip = raw.need_vip === true;
    const freeListen = raw.free_listen === true;
    const requireVipType = typeof raw.require_vip_type === "string" ? raw.require_vip_type : "";
    const rawStatus = finiteNumber(raw.status);
    const failProcess = finiteNumber(raw.fail_process);
    const bitrate = finiteNumber(raw.bitrate);
    const size = finiteNumber(raw.size);
    const extName = typeof raw.extname === "string" && raw.extname.trim() ? raw.extname.trim().toLowerCase() : undefined;

    let state: KgLiteQualityState;
    if (!exists) {
      state = "missing";
    } else if (rawStatus === null || failProcess === null) {
      state = "unknown";
    } else if (rawStatus === 0 || failProcess !== 0 || !obtainable) {
      // 不轻信上游派生 obtainable/free_listen，原始 status=0 或 fail_process!=0 判 locked。
      state = "locked";
    } else if (rawStatus === 1 && failProcess === 0 && obtainable) {
      state = allowedValues.has(tier.value) ? "available" : "locked";
    } else {
      state = "unknown";
    }

    return {
      key: tier.key,
      value: tier.value,
      label: tier.label,
      rank: tier.rank,
      state,
      exists,
      obtainable,
      needVip,
      requireVipType,
      freeListen,
      rawStatus,
      failProcess,
      ...(bitrate !== null && bitrate > 0 ? { bitrate } : {}),
      ...(extName ? { extName } : {}),
      ...(size !== null && size > 0 ? { size } : {}),
    };
  });

  return { songId: lower, qualities };
}

function purgePrivilegeCache(now: number): void {
  for (const [key, item] of privilegeCache) {
    if (item.until <= now) privilegeCache.delete(key);
  }
  while (privilegeCache.size >= PRIVILEGE_CACHE_MAX) {
    const oldest = privilegeCache.keys().next().value;
    if (oldest === undefined) break;
    privilegeCache.delete(oldest);
  }
}

export async function queryKgLiteQualities(
  params: { hash: unknown; album_id?: unknown; album_audio_id?: unknown },
  vip: boolean,
  options?: { fetcher?: typeof fetch; now?: number },
): Promise<KgLiteQualitiesResponse> {
  if (!isValidKgLiteHash(params.hash)) {
    throw new MusicLinkError(400, "歌曲标识无效");
  }
  const hash = params.hash.toLowerCase();
  const extra = sanitizeKgLiteExtra({ album_id: params.album_id, album_audio_id: params.album_audio_id });

  const { bootstrap } = await readAppConfig();
  if (!bootstrap.musicSources?.sources["kg-lite"]?.capabilities.includes("quality")) {
    throw new MusicLinkError(403, "酷狗概念版音质查询未启用");
  }
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) throw new MusicLinkError(503, "音源签名未配置");
  const base = resolveKgLiteServiceBase(bootstrap);
  const revision = getKgLiteRuntimeRevision();

  const catalog = bootstrap.musicSources.qualities["kg-lite"] ?? MUSIC_QUALITY_CATALOG["kg-lite"];
  const allowed = resolveKgLiteAllowedTiers(vip, getPlaybackQualityPolicy(), catalog);
  const allowedValues = new Set(allowed.map(tier => tier.value));

  const now = options?.now ?? Date.now();
  const cacheKey = createHash("sha256").update(JSON.stringify([
    "kg-lite-privilege", "v1", revision, base.href, hash,
    extra?.album_id ?? "", extra?.album_audio_id ?? "",
    vip ? "vip" : "non-vip", allowed.map(tier => tier.value).join(","),
    signing.as,
  ])).digest("hex");

  const hit = privilegeCache.get(cacheKey);
  if (hit && hit.until > now) return hit.value;

  return combineMusicLinkRequests(`kg-lite-priv:${cacheKey}`, async () => {
    const recheck = privilegeCache.get(cacheKey);
    if (recheck && recheck.until > Date.now()) return recheck.value;
    const dfid = await resolveKgLiteDfid(bootstrap, signing, options?.fetcher);
    const target = buildKgLitePrivilegeTarget(bootstrap, hash, extra);
    const reply = await requestProxyJson(target, signing, {
      method: "GET",
      cookie: `dfid=${dfid}`,
      bypassCache: true,
      fetcher: options?.fetcher,
    });
    if (reply.status < 200 || reply.status >= 300) {
      throw new MusicLinkError(502, "酷狗概念版音质权限查询失败");
    }
    const mapped = mapKgLitePrivilegeResponse(hash, reply.body, catalog, allowedValues);
    if (revision === getKgLiteRuntimeRevision()) {
      const writeAt = options?.now ?? Date.now();
      purgePrivilegeCache(writeAt);
      privilegeCache.set(cacheKey, { value: mapped, until: writeAt + PRIVILEGE_CACHE_TTL_MS });
    }
    return mapped;
  });
}
