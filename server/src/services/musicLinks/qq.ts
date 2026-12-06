import type { BootstrapConfig } from "../../db/configStore";
import { signGatewayUrl, type GatewaySignConfig } from "../gatewaySigner";
import { trustedMusicMediaUrl } from "./mediaProbe";
import type { LinkOperationTrace } from "./trace";
import { MusicLinkError, type MusicLinkRequest } from "./types";

export type QqQualityPreset = {
  fileType: number;
  value: string;
  label: string;
  prefix: string;
  ext: string;
  sizeField: string;
  rank: number;
  spatial: boolean;
};

export const QQ_STREAM_CDN_BASE = "https://ws.stream.qqmusic.qq.com/";

// 普通 17 档完整预设：普通立体声按质量递增 rank（0..10），空间音效与特殊编码 rank = -1（精确取链，不参与普通降档）。
export const QQ_QUALITY_PRESETS: readonly QqQualityPreset[] = [
  { fileType: 0, value: "dts_x", label: "DTS:X", prefix: "DT03", ext: "mp4", sizeField: "size_new[9]", rank: -1, spatial: true },
  { fileType: 1, value: "master", label: "臻品母带", prefix: "AI00", ext: "flac", sizeField: "size_new[0]", rank: 10, spatial: false },
  { fileType: 2, value: "atmos", label: "臻品音质 2.0", prefix: "Q000", ext: "flac", sizeField: "size_new[1]", rank: -1, spatial: true },
  { fileType: 3, value: "atmos_51", label: "臻品全景声 5.1", prefix: "Q001", ext: "flac", sizeField: "size_new[2]", rank: -1, spatial: true },
  { fileType: 4, value: "atmos_71", label: "臻品全景声 7.1", prefix: "Q003", ext: "ogg", sizeField: "size_new[6]", rank: -1, spatial: true },
  { fileType: 5, value: "dolby", label: "杜比全景声", prefix: "D004", ext: "mp4", sizeField: "size_dolby", rank: -1, spatial: true },
  { fileType: 6, value: "nac", label: "AI Codec", prefix: "TL01", ext: "nac", sizeField: "size_new[7]", rank: -1, spatial: true },
  { fileType: 7, value: "lossless", label: "SQ 无损", prefix: "F000", ext: "flac", sizeField: "size_flac", rank: 9, spatial: false },
  { fileType: 8, value: "ultra", label: "OGG 640K", prefix: "O801", ext: "ogg", sizeField: "size_new[5]", rank: 8, spatial: false },
  { fileType: 9, value: "ogg_320", label: "OGG 320K", prefix: "O800", ext: "ogg", sizeField: "size_new[3]", rank: 7, spatial: false },
  { fileType: 10, value: "ogg_192", label: "OGG 192K", prefix: "O600", ext: "ogg", sizeField: "size_192ogg", rank: 5, spatial: false },
  { fileType: 11, value: "ogg_96", label: "OGG 96K", prefix: "O400", ext: "ogg", sizeField: "size_96ogg", rank: 2, spatial: false },
  { fileType: 12, value: "high", label: "MP3 320K", prefix: "M800", ext: "mp3", sizeField: "size_320mp3", rank: 6, spatial: false },
  { fileType: 13, value: "standard", label: "标准", prefix: "M500", ext: "mp3", sizeField: "size_128mp3", rank: 3, spatial: false },
  { fileType: 14, value: "aac_192", label: "AAC 192K", prefix: "C600", ext: "m4a", sizeField: "size_192aac", rank: 4, spatial: false },
  { fileType: 15, value: "aac_96", label: "AAC 96K", prefix: "C400", ext: "m4a", sizeField: "size_96aac", rank: 1, spatial: false },
  { fileType: 16, value: "aac_48", label: "AAC 48K", prefix: "C200", ext: "m4a", sizeField: "size_48aac", rank: 0, spatial: false },
];

export const QQ_QUALITY_PRESET_MAP: ReadonlyMap<string, QqQualityPreset> = new Map(
  QQ_QUALITY_PRESETS.map(preset => [preset.value, preset]),
);

export const QQ_EXTRA_FIELDS = ["songmid", "song_id", "media_mid", "song_type", "album_mid"] as const;

const MID_RE = /^[A-Za-z0-9]{1,32}$/;
const NUMERIC_ID_RE = /^\d{1,20}$/;
const SONG_TYPE_RE = /^\d{1,4}$/;
const PREVIEW_FILENAME_RE = /^(?:try|preview|trial|free)/i;

function recordOf(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}

export function isValidQqSongMid(value: unknown): value is string {
  return typeof value === "string" && MID_RE.test(value) && !NUMERIC_ID_RE.test(value);
}

export function isValidQqMediaMid(value: unknown): value is string {
  return typeof value === "string" && MID_RE.test(value);
}

export function isValidQqSongId(value: unknown): value is string {
  return typeof value === "string" && NUMERIC_ID_RE.test(value);
}

export function normalizeQqSongType(value: unknown): string | undefined {
  if (typeof value === "number" && Number.isInteger(value) && value >= 0 && value <= 1000) {
    return String(value);
  }
  if (typeof value === "string" && SONG_TYPE_RE.test(value)) {
    const parsed = Number(value);
    if (Number.isInteger(parsed) && parsed >= 0 && parsed <= 1000) return String(parsed);
  }
  return undefined;
}

export function sanitizeQqExtra(raw: unknown): Record<string, string> | undefined {
  const input = recordOf(raw);
  const out: Record<string, string> = {};
  if (isValidQqMediaMid(input.songmid)) out.songmid = input.songmid;
  if (isValidQqMediaMid(input.media_mid)) out.media_mid = input.media_mid;
  if (isValidQqMediaMid(input.album_mid)) out.album_mid = input.album_mid;
  if (isValidQqSongId(input.song_id)) out.song_id = input.song_id;
  else if (typeof input.song_id === "number" && Number.isSafeInteger(input.song_id) && input.song_id > 0) {
    out.song_id = String(input.song_id);
  }
  const songType = normalizeQqSongType(input.song_type);
  if (songType !== undefined) out.song_type = songType;
  return Object.keys(out).length ? out : undefined;
}

export function resolveQqServiceBase(bootstrap: BootstrapConfig): URL {
  const raw = bootstrap.musicSources?.sources.qq.serviceBaseUrl
    || bootstrap.endpoints.msBaseUrl;
  if (!raw || !URL.canParse(raw)) throw new MusicLinkError(503, "QQ 音源取链未配置");
  const base = new URL(raw);
  if (!["http:", "https:"].includes(base.protocol) || base.username || base.password) {
    throw new MusicLinkError(503, "QQ 音源端点协议无效");
  }
  if (!base.pathname.endsWith("/")) base.pathname += "/";
  return base;
}

export type ParsedQqLink = {
  url: string;
  expiresAt?: number;
  upstreamResult: number;
  filename: string;
  fileType: number;
  qualityValue: string;
};

export type QqLinkParseResult =
  | { ok: true; link: ParsedQqLink }
  | { ok: false; reason: string; upstreamResult?: number };

export function parseQqLinkResponse(
  status: number,
  body: unknown,
  expectedMid: string,
  qualityValue: string,
  now = Date.now(),
): QqLinkParseResult {
  const preset = QQ_QUALITY_PRESET_MAP.get(qualityValue || "standard");
  if (!preset) return { ok: false, reason: "不支持的 QQ 音质档位" };
  if (status < 200 || status >= 300) {
    return { ok: false, reason: `QQ 上游响应异常 (${status})` };
  }
  const root = recordOf(body);
  if (Number(root.code) !== 0) {
    return { ok: false, reason: typeof root.msg === "string" && root.msg.trim() ? root.msg.trim() : "QQ 取链接口返回错误" };
  }
  const outerData = recordOf(root.data);
  const items = Array.isArray(outerData.data) ? outerData.data.map(recordOf) : [];
  if (!items.length) return { ok: false, reason: "QQ 取链结果为空" };
  const item = items.find(entry => entry.mid === expectedMid);
  if (!item) return { ok: false, reason: "QQ 返回曲目标识与请求不匹配" };

  const upstreamResult = Number(item.result ?? -1);
  if (upstreamResult !== 0) {
    return { ok: false, reason: `QQ 曲目或音质暂不可用 (${upstreamResult})`, upstreamResult };
  }
  const purl = typeof item.purl === "string" ? item.purl.trim() : "";
  const vkey = typeof item.vkey === "string" ? item.vkey.trim() : "";
  if (!purl || !vkey) {
    return { ok: false, reason: "QQ 未返回有效播放地址", upstreamResult };
  }
  const ekey = typeof item.ekey === "string" ? item.ekey.trim() : "";
  if (ekey !== "") {
    return { ok: false, reason: "暂不支持加密音频格式", upstreamResult };
  }
  const filename = typeof item.filename === "string" ? item.filename.trim() : "";
  if (!filename || PREVIEW_FILENAME_RE.test(filename)) {
    return { ok: false, reason: "QQ 返回试听或无效文件名", upstreamResult };
  }
  if (!filename.toUpperCase().startsWith(preset.prefix)) {
    return { ok: false, reason: `QQ 返回文件格式与请求音质不符 (${filename})`, upstreamResult };
  }

  let resolved: URL;
  try {
    resolved = /^https?:\/\//i.test(purl)
      ? new URL(purl)
      : purl.startsWith("//")
        ? new URL("https:" + purl)
        : new URL(purl.replace(/^\/+/, ""), QQ_STREAM_CDN_BASE);
  } catch {
    return { ok: false, reason: "QQ 返回的媒体链接格式无效", upstreamResult };
  }
  if (!trustedMusicMediaUrl(resolved.href, "qq")) {
    return { ok: false, reason: "QQ 返回的媒体链接协议受限", upstreamResult };
  }

  const expirationSec = Number(outerData.expiration);
  const expiresAt = Number.isFinite(expirationSec) && expirationSec > 0
    ? now + Math.floor(expirationSec * 1000)
    : undefined;

  return {
    ok: true,
    link: {
      url: resolved.href,
      expiresAt,
      upstreamResult: 0,
      filename,
      fileType: preset.fileType,
      qualityValue: preset.value,
    },
  };
}

export function normalizeQqPublicResponse(url: string) {
  return { code: 0, msg: "OK", data: url, success: true };
}

export function scrubQqMediaUrl(raw: string): string {
  const isRelative = !URL.canParse(raw);
  const url = isRelative ? new URL(raw, QQ_STREAM_CDN_BASE) : new URL(raw);
  for (const key of ["vkey", "ekey", "token", "auth", "cookie", "musickey", "qm_keyst", "qqmusic_key"]) {
    url.searchParams.delete(key);
  }
  return isRelative ? url.pathname.replace(/^\//, "") + url.search : url.href;
}

export function scrubQqBody(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(scrubQqBody);
  if (!value || typeof value !== "object") return value;
  const out: Record<string, unknown> = {};
  for (const [key, item] of Object.entries(value)) {
    const lower = key.toLowerCase();
    if (["vkey", "ekey", "cookie", "musickey", "qm_keyst", "qqmusic_key", "token"].includes(lower)) {
      out[key] = item === "" ? "" : "[REDACTED]";
    } else if (typeof item === "string" && (lower === "purl" || lower === "data" || lower === "url") && /(?:vkey=|ekey=|token=|auth=)/i.test(item)) {
      out[key] = scrubQqMediaUrl(item);
    } else {
      out[key] = scrubQqBody(item);
    }
  }
  return out;
}

type CachedSongDetail = {
  found: boolean;
  mid: string;
  mediaMid?: string;
  songType?: string;
  expiresAt: number;
};

const DETAIL_POSITIVE_TTL_MS = 6 * 60 * 60_000;
const DETAIL_NEGATIVE_TTL_MS = 2 * 60_000;
const DETAIL_CACHE_LIMIT = 2000;
const detailCache = new Map<string, CachedSongDetail>();
const detailInFlight = new Map<string, Promise<CachedSongDetail>>();

function readDetailCache(key: string, now = Date.now()): CachedSongDetail | undefined {
  const cached = detailCache.get(key);
  if (!cached) return undefined;
  if (cached.expiresAt <= now) {
    detailCache.delete(key);
    return undefined;
  }
  return cached;
}

function writeDetailCache(key: string, entry: CachedSongDetail): void {
  detailCache.delete(key);
  if (detailCache.size >= DETAIL_CACHE_LIMIT) {
    const oldest = detailCache.keys().next().value;
    if (oldest !== undefined) detailCache.delete(oldest);
  }
  detailCache.set(key, entry);
}

async function fetchSignedQqJson(url: URL, signing: GatewaySignConfig, fetcher: typeof fetch = fetch): Promise<{ status: number; body: unknown }> {
  const signed = signGatewayUrl("GET", url.href, "", signing);
  const response = await fetcher(signed.url, {
    method: "GET",
    headers: signed.headers,
    signal: AbortSignal.timeout(5500),
    redirect: "manual",
  });
  if (response.headers.get("content-type")?.startsWith("text/html")) {
    await response.body?.cancel().catch(() => {});
    throw new MusicLinkError(502, "QQ 详情服务暂时需要验证");
  }
  if (response.status >= 300 && response.status < 400) {
    throw new MusicLinkError(502, "QQ 详情服务返回异常跳转");
  }
  const body = response.status === 204 ? null : await response.json() as unknown;
  return { status: response.status, body };
}

async function lookupQqSongDetail(
  base: URL,
  mid: string,
  signing: GatewaySignConfig,
  fetcher?: typeof fetch,
): Promise<CachedSongDetail> {
  const cacheKey = `${base.origin}${base.pathname}:detail:${mid}`;
  const cached = readDetailCache(cacheKey);
  if (cached) return cached;

  const pending = detailInFlight.get(cacheKey);
  if (pending) return pending;

  const work = (async (): Promise<CachedSongDetail> => {
    const url = new URL(`qq/song/${encodeURIComponent(mid)}/detail`, base);
    const { status, body } = await fetchSignedQqJson(url, signing, fetcher);
    if (status < 200 || status >= 300) {
      throw new MusicLinkError(502, "QQ 歌曲详情查询失败");
    }
    const root = recordOf(body);
    if (Number(root.code) !== 0) {
      throw new MusicLinkError(502, "QQ 歌曲详情返回异常");
    }
    const track = recordOf(recordOf(root.data).track);
    const trackMid = typeof track.mid === "string" ? track.mid.trim() : "";
    if (!trackMid || trackMid !== mid) {
      const negative: CachedSongDetail = { found: false, mid, expiresAt: Date.now() + DETAIL_NEGATIVE_TTL_MS };
      writeDetailCache(cacheKey, negative);
      return negative;
    }
    const file = recordOf(track.file);
    const mediaMid = isValidQqMediaMid(file.media_mid) ? file.media_mid : undefined;
    const songType = normalizeQqSongType(track.type) ?? "0";
    const positive: CachedSongDetail = {
      found: true,
      mid: trackMid,
      mediaMid,
      songType,
      expiresAt: Date.now() + DETAIL_POSITIVE_TTL_MS,
    };
    writeDetailCache(cacheKey, positive);
    return positive;
  })();

  detailInFlight.set(cacheKey, work);
  try {
    return await work;
  } finally {
    detailInFlight.delete(cacheKey);
  }
}

async function resolveNumericSongIdToMid(
  base: URL,
  numericId: string,
  songTypeHint: string | undefined,
  signing: GatewaySignConfig,
  fetcher?: typeof fetch,
): Promise<CachedSongDetail> {
  const cacheKey = `${base.origin}${base.pathname}:query:${numericId}`;
  const cached = readDetailCache(cacheKey);
  if (cached) return cached;

  const url = new URL("qq/song/query_song", base);
  url.searchParams.set("value", numericId);
  if (songTypeHint !== undefined) url.searchParams.set("song_type", songTypeHint);
  const { status, body } = await fetchSignedQqJson(url, signing, fetcher);
  if (status < 200 || status >= 300) {
    throw new MusicLinkError(502, "QQ 单曲查询失败");
  }
  const root = recordOf(body);
  if (Number(root.code) !== 0) {
    throw new MusicLinkError(502, "QQ 单曲查询返回异常");
  }
  const tracks = Array.isArray(recordOf(root.data).tracks) ? (recordOf(root.data).tracks as unknown[]).map(recordOf) : [];
  const matched = tracks.find(item => String(item.id ?? "") === numericId && isValidQqSongMid(item.mid));
  if (!matched || !isValidQqSongMid(matched.mid)) {
    const negative: CachedSongDetail = { found: false, mid: "", expiresAt: Date.now() + DETAIL_NEGATIVE_TTL_MS };
    writeDetailCache(cacheKey, negative);
    return negative;
  }
  const file = recordOf(matched.file);
  const positive: CachedSongDetail = {
    found: true,
    mid: matched.mid,
    mediaMid: isValidQqMediaMid(file.media_mid) ? file.media_mid : undefined,
    songType: normalizeQqSongType(matched.type) ?? "0",
    expiresAt: Date.now() + DETAIL_POSITIVE_TTL_MS,
  };
  writeDetailCache(cacheKey, positive);
  return positive;
}

export async function enrichQqRequest(
  request: MusicLinkRequest,
  bootstrap: BootstrapConfig,
  signing: GatewaySignConfig,
  trace?: LinkOperationTrace,
  fetcher?: typeof fetch,
): Promise<MusicLinkRequest> {
  const base = resolveQqServiceBase(bootstrap);
  const extra = sanitizeQqExtra(request.extra) ?? {};
  let mid = isValidQqSongMid(request.id)
    ? request.id
    : isValidQqSongMid(extra.songmid)
      ? extra.songmid
      : undefined;
  let mediaMid = isValidQqMediaMid(extra.media_mid) ? extra.media_mid : undefined;
  let songType = normalizeQqSongType(extra.song_type);

  if (!mid && isValidQqSongId(request.id)) {
    trace?.add("qq_detail_enrich", { mode: "query_song", songId: request.id });
    const queried = await resolveNumericSongIdToMid(base, request.id, songType, signing, fetcher);
    if (!queried.found || !queried.mid) {
      throw new MusicLinkError(404, "未找到对应的 QQ 歌曲信息");
    }
    mid = queried.mid;
    mediaMid = mediaMid ?? queried.mediaMid;
    songType = songType ?? queried.songType;
  }

  if (!mid) {
    throw new MusicLinkError(400, "QQ 歌曲标识无效");
  }

  if (!mediaMid || songType === undefined) {
    trace?.add("qq_detail_enrich", { mode: "song_detail", mid });
    const detail = await lookupQqSongDetail(base, mid, signing, fetcher);
    if (!detail.found) {
      throw new MusicLinkError(404, "QQ 歌曲不存在或已下架");
    }
    mediaMid = mediaMid ?? detail.mediaMid;
    songType = songType ?? detail.songType;
  }

  if (!mediaMid) {
    throw new MusicLinkError(404, "QQ 歌曲媒体标识缺失");
  }

  return {
    ...request,
    id: mid,
    value: request.value || "standard",
    extra: {
      ...extra,
      songmid: mid,
      media_mid: mediaMid,
      song_type: songType ?? "0",
    },
  };
}

export function buildQqLinkTarget(request: MusicLinkRequest, bootstrap: BootstrapConfig): { url: URL; method: "GET"; body: "" } {
  const base = resolveQqServiceBase(bootstrap);
  const quality = request.value || "standard";
  const preset = QQ_QUALITY_PRESET_MAP.get(quality);
  if (!preset) {
    throw new MusicLinkError(400, "不支持的 QQ 音质档位");
  }
  const extra = sanitizeQqExtra(request.extra) ?? {};
  const mid = isValidQqSongMid(request.id) ? request.id : extra.songmid;
  if (!mid || !isValidQqSongMid(mid)) {
    throw new MusicLinkError(400, "QQ 歌曲标识无效");
  }
  const url = new URL(`qq/song/${encodeURIComponent(mid)}/url`, base);
  url.searchParams.set("file_type", String(preset.fileType));
  if (extra.media_mid) url.searchParams.set("media_mid", extra.media_mid);
  url.searchParams.set("song_type", extra.song_type ?? "0");
  return { url, method: "GET", body: "" };
}

export function clearQqDetailCacheForTests(): void {
  detailCache.clear();
  detailInFlight.clear();
}
