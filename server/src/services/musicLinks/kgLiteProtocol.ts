import { KG_LITE_QUALITY_VALUES, KG_LITE_QUALITY_VALUE_SET, MUSIC_QUALITY_CATALOG, type MusicQualityTier } from "../../config/musicQualityCatalog";
import { type PlaybackQualityPolicy } from "../../config/playbackQualityPolicy";
import type { BootstrapConfig } from "../../db/configStore";
import { buildProxyTarget } from "../musicProxy/request";
import { allowedPlaybackTiers } from "./playbackQualityPolicy";
import { MusicLinkError, type MusicLinkRequest } from "./types";

const KG_LITE_EXTRA_VALUE = /^[A-Za-z0-9_-]{1,64}$/;
const KG_LITE_HASH = /^[a-f0-9]{32}$/i;

export const KG_LITE_QUALITY_RANK_MAP: ReadonlyMap<string, number> = new Map(
  MUSIC_QUALITY_CATALOG["kg-lite"].map(tier => [tier.value, tier.rank]),
);

function recordOf(value: unknown): Record<string, unknown> {
  return value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
}

function firstUrl(value: unknown): string | undefined {
  if (typeof value === "string") return value.trim() || undefined;
  if (Array.isArray(value)) return value.find((item): item is string => typeof item === "string" && Boolean(item.trim()))?.trim();
}

export function isValidKgLiteHash(value: unknown): value is string {
  return typeof value === "string" && KG_LITE_HASH.test(value);
}

export function isValidKgLiteQualityValue(value: unknown): value is string {
  return typeof value === "string" && KG_LITE_QUALITY_VALUE_SET.has(value);
}

export function sanitizeKgLiteExtra(raw: unknown): Record<string, string> | undefined {
  const input = recordOf(raw);
  const out: Record<string, string> = {};
  for (const key of ["album_id", "album_audio_id"] as const) {
    const val = input[key];
    let normalized = "";
    if (typeof val === "string") normalized = val.trim();
    else if (typeof val === "number" && Number.isSafeInteger(val) && val > 0) normalized = String(val);
    if (normalized && KG_LITE_EXTRA_VALUE.test(normalized)) out[key] = normalized;
  }
  return Object.keys(out).length ? out : undefined;
}

export function parseOptionalDurationMs(raw: unknown): number | undefined {
  if (raw === undefined || raw === null || raw === "") return undefined;
  if (typeof raw !== "number" || !Number.isSafeInteger(raw) || raw <= 0 || raw > 86_400_000) {
    throw new MusicLinkError(400, "曲目时长参数无效");
  }
  return raw;
}

export function resolveKgLiteServiceBase(bootstrap: BootstrapConfig): URL {
  const raw = bootstrap.musicSources?.sources["kg-lite"]?.serviceBaseUrl?.trim();
  if (!raw || !URL.canParse(raw)) throw new MusicLinkError(503, "酷狗概念版音源未配置");
  const base = new URL(raw);
  if (base.protocol !== "https:" || base.username || base.password || base.search || base.hash) {
    throw new MusicLinkError(503, "酷狗概念版音源端点协议无效");
  }
  return base;
}

export function buildKgLiteLinkTarget(
  request: MusicLinkRequest,
  bootstrap: BootstrapConfig,
): { url: URL; method: "GET"; body: "" } {
  const base = resolveKgLiteServiceBase(bootstrap);
  const query = new URLSearchParams({ hash: request.id.toLowerCase(), quality: request.value || "128" });
  if (request.extra?.album_id) query.set("album_id", request.extra.album_id);
  if (request.extra?.album_audio_id) query.set("album_audio_id", request.extra.album_audio_id);
  return { url: buildProxyTarget("kg-lite", base, "link", query), method: "GET", body: "" };
}

export function buildKgLiteRegistrationTarget(bootstrap: BootstrapConfig): { url: URL; method: "GET"; body: "" } {
  const base = resolveKgLiteServiceBase(bootstrap);
  return { url: buildProxyTarget("kg-lite", base, "register"), method: "GET", body: "" };
}

export function buildKgLitePrivilegeTarget(
  bootstrap: BootstrapConfig,
  hash: string,
  extra?: Record<string, string>,
): URL {
  const base = resolveKgLiteServiceBase(bootstrap);
  const query = new URLSearchParams({
    hash: hash.toLowerCase(),
    qualities: KG_LITE_QUALITY_VALUES.join(","),
  });
  if (extra?.album_id) query.set("album_id", extra.album_id);
  if (extra?.album_audio_id) query.set("album_audio_id", extra.album_audio_id);
  return buildProxyTarget("kg-lite", base, "privilege-lite", query);
}

function hasBlockedFailProcess(obj: Record<string, unknown>): boolean {
  const raw = obj.fail_process ?? obj.failProcess;
  if (Array.isArray(raw)) return raw.some(item => /(?:buy|pkg)/i.test(String(item)));
  if (typeof raw === "string") return /(?:buy|pkg)/i.test(raw);
  return false;
}

function hasNonZeroErrorCode(obj: Record<string, unknown>): boolean {
  if (obj.error_code != null && Number(obj.error_code) !== 0) return true;
  if (obj.errcode != null && Number(obj.errcode) !== 0) return true;
  return false;
}

function mediaPayloadOf(body: unknown): { root: Record<string, unknown>; payload: Record<string, unknown>; nested: boolean } {
  const root = recordOf(body);
  if (firstUrl(root.url) ?? firstUrl(root.backupUrl)) return { root, payload: root, nested: false };
  if (root.data && typeof root.data === "object" && !Array.isArray(root.data)) {
    return { root, payload: recordOf(root.data), nested: true };
  }
  return { root, payload: root, nested: false };
}

export function extractKgLiteMediaUrl(body: unknown): string | undefined {
  const { root, payload, nested } = mediaPayloadOf(body);
  if (hasNonZeroErrorCode(root) || Number(root.status) !== 1 || hasBlockedFailProcess(root)) return;
  if (nested) {
    if (hasNonZeroErrorCode(payload) || hasBlockedFailProcess(payload)) return;
    if (payload.status != null && Number(payload.status) !== 1) return;
  }
  const privStatus = nested ? (payload.priv_status ?? root.priv_status) : root.priv_status;
  if (Number(privStatus) !== 1) return;
  return firstUrl(payload.url) ?? firstUrl(payload.backupUrl);
}

export function extractKgLiteExpiry(body: unknown): number | undefined {
  const { root, payload } = mediaPayloadOf(body);
  const epoch = Number(payload.expiresAt ?? root.expiresAt);
  if (!Number.isSafeInteger(epoch)) return;
  if (epoch >= 1_000_000_000_000) return epoch;
  if (epoch >= 1_000_000_000) return epoch * 1000;
}

function hasClipOffset(obj: Record<string, unknown>): boolean {
  const offset = obj.hash_offset;
  if (!offset || typeof offset !== "object" || Array.isArray(offset)) return false;
  const rec = recordOf(offset);
  return Number(rec.end_ms ?? 0) > 0 || Number(rec.end_byte ?? 0) > 0 || Boolean(rec.offset_hash);
}

export function isKgLiteFullMedia(body: unknown, url: string | undefined, durationMs?: number | null): boolean {
  if (!url || !URL.canParse(url)) return false;
  const media = new URL(url);
  if (/(?:^|\/)(?:preview|trial|free[-_]?part)(?:\/|$)/i.test(media.pathname)) return false;
  const { root, payload } = mediaPayloadOf(body);
  for (const obj of [root, payload]) {
    if (obj.is_preview === true || [1, "1"].includes(obj.is_preview as number | string)) return false;
    if ([true, 1, "1"].includes(obj.free_part as string | number | boolean)) return false;
    if (hasBlockedFailProcess(obj) || hasClipOffset(obj)) return false;
  }
  const timeLengthSec = Number(payload.timeLength ?? root.timeLength ?? 0);
  if (durationMs && durationMs > 0 && Number.isFinite(timeLengthSec) && timeLengthSec > 0) {
    // 70% 仅作明显截短防御下限，不单独作为完整证明。
    if (timeLengthSec * 1000 < durationMs * 0.7) return false;
  }
  return true;
}

export function detectKgLiteActualQuality(requestedValue: string, body: unknown): string | undefined {
  const { payload } = mediaPayloadOf(body);
  const bitRate = Number(payload.bitRate ?? payload.bitrate ?? 0);
  const extName = String(payload.extName ?? payload.extname ?? "").trim().toLowerCase();
  const isHashBackup = Number(payload.is_hash_backup ?? 0) === 1;
  const qField = payload.q !== undefined ? Number(payload.q) : undefined;

  if (isHashBackup || (bitRate > 0 && bitRate <= 192_000 && (!extName || extName === "mp3" || extName === "ogg"))) {
    return "128";
  }
  if (requestedValue === "128") return bitRate > 256_000 ? undefined : "128";
  if (requestedValue === "320") return bitRate >= 256_000 && bitRate < 500_000 ? "320" : undefined;
  if (requestedValue === "flac") return extName === "flac" && bitRate >= 500_000 ? "flac" : undefined;
  if (requestedValue === "high") return extName === "flac" && bitRate >= 1_400_000 ? "high" : undefined;
  if (requestedValue === "acappella") {
    if (isHashBackup || (extName === "mp3" && qField === 0)) return "128";
    return bitRate === 0 || bitRate >= 192_000 ? requestedValue : undefined;
  }
  if (
    requestedValue === "viper_atmos"
    || requestedValue === "viper_clear"
    || requestedValue === "viper_tape"
    || requestedValue === "viper_hifi"
    || requestedValue === "dolby"
    || requestedValue === "multichannel"
    || requestedValue === "super"
  ) {
    if (isHashBackup || (extName === "mp3" && qField === 0)) return "128";
    return bitRate === 0 || bitRate >= 320_000 ? requestedValue : undefined;
  }
  return undefined;
}

export type KgLiteFailure = {
  stopFallback: boolean;
  status: number;
  code: string;
  message: string;
};

export function classifyKgLiteFailure(httpStatus: number, body: unknown): KgLiteFailure {
  const root = recordOf(body);
  const errcode = root.errcode != null ? Number(root.errcode) : undefined;
  const errorCode = root.error_code != null ? Number(root.error_code) : undefined;
  const status = root.status != null ? Number(root.status) : undefined;
  const tracker = recordOf(root.tracker_through);

  if (errcode === 20028 || errorCode === 20028) {
    return { stopFallback: true, status: 502, code: "KG_LITE_VERIFY_REQUIRED", message: "酷狗概念版需要验证，请稍后重试" };
  }
  if (errorCode === 35104) {
    // 明确忽略上游 quality_degradable=1，不存在的 Hash 禁止降档重试。
    return { stopFallback: true, status: 404, code: "KG_LITE_HASH_NOT_FOUND", message: "歌曲资源不存在" };
  }
  if (errorCode === 20010) {
    return { stopFallback: true, status: 400, code: "KG_LITE_INVALID_QUALITY", message: "音质参数无效" };
  }
  if (status === 3) {
    return { stopFallback: true, status: 400, code: "KG_LITE_METADATA_REQUIRED", message: "缺少专辑或音频元数据，无法获取播放链接" };
  }
  if (httpStatus === 429 || httpStatus === 503) {
    return { stopFallback: true, status: 503, code: "KG_LITE_UPSTREAM_BUSY", message: "音源服务繁忙，请稍后重试" };
  }
  if (Number(tracker.musicpack_advance) === 1) {
    return { stopFallback: true, status: 403, code: "KG_LITE_PAID_REQUIRED", message: "该歌曲暂不支持免费播放" };
  }
  if (status === 2) {
    return { stopFallback: false, status: 403, code: "KG_LITE_TIER_UNAVAILABLE", message: "当前音质暂不可用" };
  }
  return {
    stopFallback: httpStatus >= 500 || httpStatus === 0,
    status: httpStatus >= 400 ? httpStatus : 502,
    code: "KG_LITE_UPSTREAM_FAILED",
    message: "酷狗概念版取链失败",
  };
}

export function resolveKgLiteAllowedTiers(
  vip: boolean,
  policy: PlaybackQualityPolicy,
  catalog: readonly MusicQualityTier[] = MUSIC_QUALITY_CATALOG["kg-lite"],
): MusicQualityTier[] {
  const valid = allowedPlaybackTiers("kg-lite", catalog, catalog.length);
  if (!valid.length) throw new MusicLinkError(403, "酷狗概念版暂无可用播放音质");
  if (vip) return valid;
  if (policy.lowestQualityRouteEnabled) return valid.slice(0, 1);
  return valid;
}

export function planKgLiteCandidates(
  requestedValue: string,
  allowFallback: boolean,
  allowed: readonly MusicQualityTier[],
): { candidates: MusicQualityTier[]; routedToLowest: boolean } {
  const byRankDesc = [...allowed].sort((a, b) => b.rank - a.rank);
  if (!requestedValue) {
    // 自动播放默认从 320（若允许）开始逐档降级到 128，不升级。
    const defaultStart = allowed.find(t => t.value === "320") ?? allowed[0];
    const startRank = defaultStart.rank;
    const candidates = allowFallback
      ? byRankDesc.filter(t => t.rank <= startRank)
      : [defaultStart];
    return { candidates, routedToLowest: false };
  }
  const exact = allowed.find(t => t.value === requestedValue);
  if (!exact) {
    const lowest = [...allowed].sort((a, b) => a.rank - b.rank)[0];
    return { candidates: [lowest], routedToLowest: true };
  }
  if (!allowFallback) return { candidates: [exact], routedToLowest: false };
  return { candidates: byRankDesc.filter(t => t.rank <= exact.rank), routedToLowest: false };
}
