import { identityRevision } from "../account/accountIdentity";
import { publicRequestCache } from "../requestCache/cacheManager";
import {
  getAccountSession,
  getCachedBootstrapSync,
  getStartupServiceState,
  requestSignedGateway,
} from "../system/systemClient";
import {
  canMusicSource,
  getKgLiteServiceBaseUrl,
  sanitizeMusicServiceExtra,
  type MusicCapability,
} from "../../src/musicQuality/musicSourceRuntime";
import { getQualityAccessLevel } from "../../src/musicQuality/musicQualityPolicy";
import type {
  KgLiteQualityItemDto,
  KgLiteQualityState,
  KgLiteSongQualitiesDto,
  KgLiteSongQualitiesParams,
} from "../../src/types/kgLite";
import { requestMusicReadonlyProxy, requestPlaybackLinkPost } from "./playbackLinkClient";

const KG_LITE_HASH_PATTERN = /^[a-zA-Z0-9_-]{1,64}$/;
const QUALITIES_CACHE_TTL_MS = 60_000;
const QUALITIES_CACHE_MAX_ENTRIES = 128;

export type KgLiteCanonicalSearchTrack = {
  id: string;
  source: "kg-lite";
  urlParam: string;
  name: string;
  singer: string;
  album: string;
  cover: string;
  duration: number;
  durationMs: number;
  vip: boolean;
  playable: true;
  musicServiceExtra?: Record<string, string>;
};

export type KgLiteSearchResult = {
  route: "kg-lite";
  items: KgLiteCanonicalSearchTrack[];
  total: number;
  nextPage: number;
  hasMore: boolean;
};

type QualitiesCacheEntry = {
  expiresAt: number;
  data: KgLiteSongQualitiesDto;
};

const qualitiesCache = new Map<string, QualitiesCacheEntry>();

export function clearKgLiteQualitiesCache() {
  qualitiesCache.clear();
}

/** 仅读取 sources["kg-lite"].serviceBaseUrl，严禁回退 msBaseUrl 或 kgBaseUrl。 */
export function resolveKgLiteServiceBaseUrl(capability: MusicCapability): string | null {
  const localMode = Boolean(getStartupServiceState().localMode);
  const bootstrap = getCachedBootstrapSync();
  if (localMode || !canMusicSource("kg-lite", capability, bootstrap, localMode)) {
    return null;
  }
  return getKgLiteServiceBaseUrl(bootstrap);
}

export function mapKgLiteSearchSong(raw: unknown): KgLiteCanonicalSearchTrack | null {
  if (!raw || typeof raw !== "object") return null;
  const item = raw as Record<string, unknown>;
  const fileHash = toTrimmedString(item.FileHash);
  if (!fileHash) return null;

  const oriName = toTrimmedString(item.OriSongName);
  const suffix = toTrimmedString(item.Suffix);
  const songName = toTrimmedString(item.SongName);
  const name = (oriName ? oriName + suffix : songName).trim();
  if (!name) return null;

  const singerName = toTrimmedString(item.SingerName) || extractSingers(item.Singers);
  const albumName = toTrimmedString(item.AlbumName);
  const durationRaw = Number(item.Duration ?? 0);
  const durationMs = Number.isFinite(durationRaw) && durationRaw > 0
    ? Math.round(durationRaw > 6000 ? durationRaw : durationRaw * 1000)
    : 0;
  const rawCover = toTrimmedString(item.Image) || toTrimmedString(item.AlbumImage);
  const cover = rawCover.startsWith("//") ? `https:${rawCover}` : rawCover;

  // 精确映射：AlbumID -> album_id（空串省略），MixSongID -> album_audio_id（严禁映射 Audioid / AlbumAudioID）
  const rawAlbumId = toTrimmedString(item.AlbumID);
  const rawMixSongId = toPositiveIdString(item.MixSongID);
  const extra = sanitizeMusicServiceExtra("kg-lite", {
    ...(rawAlbumId ? { album_id: rawAlbumId } : {}),
    ...(rawMixSongId ? { album_audio_id: rawMixSongId } : {}),
  });

  const payType = Number(item.PayType ?? 0);
  const privilege = Number(item.Privilege ?? 0);

  return {
    id: fileHash,
    source: "kg-lite",
    urlParam: fileHash,
    name,
    singer: singerName,
    album: albumName,
    cover,
    duration: durationMs,
    durationMs,
    vip: payType === 1 || payType === 3 || privilege >= 10,
    playable: true,
    ...(extra ? { musicServiceExtra: extra } : {}),
  };
}

/**
 * 强校验 status === 1 && error_code === 0，避免越界分页 502/152 等异常被误判成功。
 */
export function parseKgLiteSearchResponse(
  response: unknown,
  page: number,
  pageSize: number,
): KgLiteSearchResult {
  if (!response || typeof response !== "object") {
    throw new Error("酷狗概念版搜索响应无效");
  }
  const body = response as Record<string, unknown>;
  if (body.status !== 1 || body.error_code !== 0) {
    const detail = toTrimmedString(body.error_msg) || `status=${String(body.status)}, error_code=${String(body.error_code)}`;
    throw new Error(`酷狗概念版搜索失败: ${detail}`);
  }
  const data = body.data;
  if (!data || typeof data !== "object") {
    throw new Error("酷狗概念版搜索缺少 data 字段");
  }
  const dataObj = data as Record<string, unknown>;
  const rawLists = Array.isArray(dataObj.lists)
    ? dataObj.lists
    : Array.isArray(dataObj.songs)
      ? dataObj.songs
      : [];
  const items = rawLists
    .map(mapKgLiteSearchSong)
    .filter((row): row is KgLiteCanonicalSearchTrack => row !== null);
  const totalRaw = Number(dataObj.total ?? items.length);
  const total = Number.isFinite(totalRaw) && totalRaw >= 0 ? Math.trunc(totalRaw) : items.length;
  const loadedCount = (page - 1) * pageSize + items.length;
  const hasMore = items.length > 0 && (total > 0 ? loadedCount < total : items.length >= pageSize);
  return {
    route: "kg-lite",
    items,
    total,
    nextPage: page,
    hasMore,
  };
}

export async function searchKgLiteSongs(
  keywords: string,
  page = 1,
  pageSize = 20,
): Promise<KgLiteSearchResult> {
  const trimmed = keywords.trim();
  if (!trimmed) {
    return { route: "kg-lite", items: [], total: 0, nextPage: page, hasMore: false };
  }
  const baseUrl = resolveKgLiteServiceBaseUrl("search");
  if (!baseUrl) {
    throw new Error("酷狗概念版搜索未启用或服务地址未配置");
  }
  const searchUrl = buildServiceUrl(baseUrl, "search", {
    keywords: trimmed,
    type: "song",
    page,
    pagesize: pageSize,
  });
  return publicRequestCache.load(
    "songSearch",
    `kg-lite|${baseUrl}`,
    [trimmed, page, pageSize],
    (result: KgLiteSearchResult) => result.items.length > 0,
    async () => {
      const response = await requestSignedGateway<unknown>(searchUrl);
      return parseKgLiteSearchResponse(response, page, pageSize);
    },
    undefined,
    true,
    false,
    (result: KgLiteSearchResult) => result.total === 0 && result.items.length === 0,
  );
}

export type KgLitePlaybackLinkParams = {
  id: string;
  quality?: string;
  allowFallback?: boolean;
  durationMs?: number;
  extra?: Record<string, string>;
  onQuality?: (key: string) => void;
};

export function buildKgLitePlaybackRequestBody(params: Omit<KgLitePlaybackLinkParams, "onQuality">) {
  const id = params.id.trim();
  if (!id || !KG_LITE_HASH_PATTERN.test(id)) {
    throw new Error("酷狗概念版歌曲标识无效");
  }
  const quality = params.quality?.trim() || undefined;
  const allowFallback = quality ? params.allowFallback !== false : true;
  const durationMs = typeof params.durationMs === "number" && Number.isFinite(params.durationMs) && params.durationMs > 0
    ? Math.round(params.durationMs)
    : undefined;
  const extra = sanitizeMusicServiceExtra("kg-lite", params.extra);
  return {
    id,
    ...(quality ? { quality } : {}),
    allowFallback,
    ...(durationMs ? { durationMs } : {}),
    ...(extra ? { extra } : {}),
  };
}

export function extractKgLiteMediaUrl(payload: unknown): string {
  if (!payload || typeof payload !== "object") return "";
  const root = payload as Record<string, unknown>;
  if (containsRejectedFailProcess(root.fail_process)) return "";
  if (typeof root.status === "number" && root.status !== 1) return "";
  if (typeof root.priv_status === "number" && root.priv_status !== 1) return "";

  const data = root.data;
  if (data && typeof data === "object" && !Array.isArray(data)) {
    const nested = data as Record<string, unknown>;
    if (containsRejectedFailProcess(nested.fail_process)) return "";
    if (typeof nested.status === "number" && nested.status !== 1) return "";
    if (typeof nested.priv_status === "number" && nested.priv_status !== 1) return "";
    const nestedUrl = firstValidHttpUrl(nested.url) || firstValidHttpUrl(nested.backupUrl);
    if (nestedUrl) return nestedUrl;
  } else if (typeof data === "string") {
    const direct = firstValidHttpUrl(data);
    if (direct) return direct;
  }

  return firstValidHttpUrl(root.url) || firstValidHttpUrl(root.backupUrl) || "";
}

/**
 * 酷狗概念版播放取链：单次 POST /api/music/v2/kg-lite/song/url?purpose=play，
 * 严禁本地多档循环，由 Server 在单次请求内完成降级与额度计次。
 */
export async function resolveKgLitePlaybackUrl(params: KgLitePlaybackLinkParams): Promise<string> {
  const baseUrl = resolveKgLiteServiceBaseUrl("play");
  if (!baseUrl) {
    throw new Error("酷狗概念版播放未启用或服务地址未配置");
  }
  const body = buildKgLitePlaybackRequestBody(params);
  const payload = await requestPlaybackLinkPost("/kg-lite/song/url", body, params.onQuality);
  return extractKgLiteMediaUrl(payload);
}

export function normalizeKgLiteQualityState(raw: unknown): KgLiteQualityState {
  if (typeof raw !== "string") return "unknown";
  switch (raw.trim().toLowerCase()) {
    case "available":
      return "available";
    case "locked":
      return "locked";
    case "missing":
      return "missing";
    default:
      return "unknown";
  }
}

export function parseKgLiteQualitiesResponse(payload: unknown): KgLiteSongQualitiesDto {
  if (!payload || typeof payload !== "object") {
    throw new Error("音质权限响应格式无效");
  }
  const root = payload as Record<string, unknown>;
  if (root.success === false) {
    throw new Error(toTrimmedString(root.msg) || "查询音质权限失败");
  }
  if (typeof root.code === "number" && root.code !== 0) {
    throw new Error(toTrimmedString(root.msg) || `查询音质权限失败(${root.code})`);
  }
  const container = (root.data && typeof root.data === "object" ? root.data : root) as Record<string, unknown>;
  if (!Array.isArray(container.qualities)) {
    throw new Error("音质权限响应缺少 qualities 列表");
  }
  const qualities: KgLiteQualityItemDto[] = container.qualities
    .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === "object"))
    .map((item) => ({
      key: toTrimmedString(item.key),
      value: toTrimmedString(item.value),
      state: normalizeKgLiteQualityState(item.state),
      exists: item.exists === true,
      obtainable: item.obtainable === true,
      needVip: item.needVip === true,
      requireVipType: typeof item.requireVipType === "string" ? item.requireVipType : null,
      freeListen: item.freeListen === true,
      rawStatus: typeof item.rawStatus === "number" ? item.rawStatus : null,
      failProcess: typeof item.failProcess === "number" ? item.failProcess : null,
      ...(typeof item.bitrate === "number" ? { bitrate: item.bitrate } : {}),
      ...(typeof item.extName === "string" ? { extName: item.extName } : {}),
      ...(typeof item.size === "number" ? { size: item.size } : {}),
    }))
    .filter((item) => Boolean(item.key || item.value));

  return {
    songId: toTrimmedString(container.songId),
    qualities,
  };
}

/**
 * 按需查询酷狗概念版单曲音质四态权限（GET /api/music/v2/kg-lite/song/qualities），
 * 带 60 秒内存短缓存，按 endpoint + 账号授权上下文 + hash + extra 隔离。
 */
export async function fetchKgLiteSongQualities(
  params: KgLiteSongQualitiesParams,
): Promise<KgLiteSongQualitiesDto> {
  const baseUrl = resolveKgLiteServiceBaseUrl("quality");
  if (!baseUrl) {
    throw new Error("酷狗概念版音质查询未启用或服务地址未配置");
  }
  const hash = typeof params?.hash === "string" ? params.hash.trim() : "";
  if (!hash || !KG_LITE_HASH_PATTERN.test(hash)) {
    throw new Error("无效的酷狗概念版歌曲标识");
  }
  const extra = sanitizeMusicServiceExtra("kg-lite", {
    album_id: params.albumId,
    album_audio_id: params.albumAudioId,
  });
  const session = getAccountSession();
  const bootstrap = getCachedBootstrapSync();
  const authContext = [
    identityRevision(),
    session.loggedIn ? session.user.id : "guest",
    getQualityAccessLevel(session),
    bootstrap?.playbackQuality?.nonVipQualityCount ?? 1,
  ].join(":");
  const cacheKey = [
    "kg-lite",
    baseUrl,
    authContext,
    hash,
    extra?.album_id ?? "",
    extra?.album_audio_id ?? "",
  ].join("|");

  const now = Date.now();
  const cached = qualitiesCache.get(cacheKey);
  if (cached && cached.expiresAt > now) {
    return cached.data;
  }

  const query: Record<string, string> = {
    hash,
    ...(extra?.album_id ? { album_id: extra.album_id } : {}),
    ...(extra?.album_audio_id ? { album_audio_id: extra.album_audio_id } : {}),
  };
  const result = await requestMusicReadonlyProxy<unknown>("/kg-lite/song/qualities", { query });
  const parsed = parseKgLiteQualitiesResponse(result.payload);

  if (qualitiesCache.size >= QUALITIES_CACHE_MAX_ENTRIES) {
    for (const [k, entry] of qualitiesCache.entries()) {
      if (entry.expiresAt <= now) qualitiesCache.delete(k);
    }
    if (qualitiesCache.size >= QUALITIES_CACHE_MAX_ENTRIES) {
      const oldest = qualitiesCache.keys().next().value;
      if (oldest) qualitiesCache.delete(oldest);
    }
  }
  qualitiesCache.set(cacheKey, { expiresAt: now + QUALITIES_CACHE_TTL_MS, data: parsed });
  return parsed;
}

function buildServiceUrl(
  baseUrl: string,
  route: string,
  params: Record<string, string | number | undefined>,
) {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(route.replace(/^\/+/, ""), normalizedBase);
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) url.searchParams.set(key, String(value));
  }
  return url.toString();
}

function containsRejectedFailProcess(value: unknown): boolean {
  const isRejectToken = (item: unknown) =>
    typeof item === "string" && ["buy", "pkg"].includes(item.trim().toLowerCase());
  if (Array.isArray(value)) return value.some(isRejectToken);
  return isRejectToken(value);
}

function firstValidHttpUrl(value: unknown): string {
  const candidates = Array.isArray(value) ? value : [value];
  for (const item of candidates) {
    if (typeof item !== "string") continue;
    const trimmed = item.trim();
    if (!trimmed) continue;
    try {
      const parsed = new URL(trimmed);
      if (parsed.protocol === "http:" || parsed.protocol === "https:") {
        return parsed.toString();
      }
    } catch {
      // ignore invalid URL
    }
  }
  return "";
}

function extractSingers(rows: unknown): string {
  if (!Array.isArray(rows)) return "";
  return rows
    .map((item) => {
      if (!item || typeof item !== "object") return "";
      const row = item as Record<string, unknown>;
      return toTrimmedString(row.name) || toTrimmedString(row.author_name);
    })
    .filter(Boolean)
    .join("、");
}

function toTrimmedString(value: unknown): string {
  if (typeof value === "string") return value.trim();
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}

function toPositiveIdString(value: unknown): string {
  const text = toTrimmedString(value);
  if (!text || text === "0") return "";
  return text;
}
