import type { SyncChangeInput } from "../db/syncStore";
import { isValidKgLiteHash, sanitizeKgLiteExtra } from "./musicLinks/kgLiteProtocol";
import { QQ_EXTRA_FIELDS, sanitizeQqExtra } from "./musicLinks/qq";

export class SyncValidationError extends Error {}
type Payload = Record<string, unknown>;
const uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
const localId = new RegExp(`^${uuid}:${uuid}$`, "i");
const identifier = /^[a-zA-Z0-9][a-zA-Z0-9:_-]{0,127}$/;
const miguPlaybackFields = new Set(["content_id", "resource_type", "format_type", "copyright_id", "song_id", "album_id"]);
const qqPlaybackFields = new Set<string>(QQ_EXTRA_FIELDS);
const localFields = new Set(["source", "id", "urlParam", "name", "singer", "album", "duration", "durationMs", "cover", "sortOrder"]);

function containsPrivateLocation(value: string): boolean {
  const text = value.trim();
  // 分隔符本身可以出现在歌名/歌手中，只拦绝对路径及 URI 形态。
  return /^[\\/]\S/.test(text)
    || /\b[a-z]:[\\/]/i.test(text)
    || /(?:^|\s)\\\\\S/.test(text)
    || /(?:^|[\s("'=])[/\\](?:[^/\\\s]+[/\\])+[^/\\\s]+/.test(text)
    || /\b(?:file|content):|\b[a-z][a-z0-9+.-]*:\/\//i.test(text);
}

export function playlistId(itemKey: string): string | null {
  const separator = itemKey.indexOf("|");
  return separator > 0 ? itemKey.slice(0, separator) : null;
}

/** 仅保护明确约定的扩展；基础字段仍整份替换，墓碑不继承字段。 */
export function mergeSyncPayload(change: SyncChangeInput, previous?: unknown): Payload {
  if (change.action === "delete") return {};
  const payload = { ...(change.payload as Payload ?? {}) };
  const old = previous as Payload | undefined;
  const fields = change.itemType === "user_playlist" ? ["coverResource", "coverPreset"]
    : change.itemType === "playlist_track" ? ["sortOrder"]
    : change.itemType === "library_sort" ? ["orderedKeys"]
    : [];
  if (["migu", "qq", "kg-lite"].some(source => isTrackOfSource(change, payload, source))) fields.push("musicServiceExtra");
  for (const field of fields)
    if (!Object.prototype.hasOwnProperty.call(payload, field) && old && Object.prototype.hasOwnProperty.call(old, field)) payload[field] = old[field];
  validateSyncPayload({ ...change, payload });
  return payload;
}

function isTrackOfSource(change: SyncChangeInput, p: Payload, source: string): boolean {
  if (p.source !== source || typeof p.id !== "string" || !p.id || (source === "kg-lite" && !isValidKgLiteHash(p.id))) return false;
  const key = source + ":" + p.id;
  return change.itemType === "favorite_song" ? change.itemKey === key
    : change.itemType === "playlist_track" && Boolean(playlistId(change.itemKey)) && change.itemKey === playlistId(change.itemKey) + "|" + key;
}

export function validateSyncPayload(change: SyncChangeInput): void {
  if (change.action === "delete") return;
  const p = change.payload as Payload;
  if ((change.itemType === "favorite_song" || change.itemType === "playlist_track") && p.musicServiceExtra !== undefined) {
    const fields = p.musicServiceExtra;
    if (!fields || typeof fields !== "object" || Array.isArray(fields)) {
      throw new SyncValidationError("收藏取链字段格式无效");
    }
    if (isTrackOfSource(change, p, "migu")) {
      if (Object.entries(fields).some(([key, value]) =>
        !miguPlaybackFields.has(key) || typeof value !== "string" || !/^[a-zA-Z0-9_-]{1,191}$/.test(value))) {
        throw new SyncValidationError("收藏取链字段仅支持合法的咪咕歌曲标识");
      }
    } else if (isTrackOfSource(change, p, "qq")) {
      const entries = Object.entries(fields);
      const sanitized = sanitizeQqExtra(fields) ?? {};
      if (entries.some(([key]) => !qqPlaybackFields.has(key)) || Object.keys(sanitized).length !== entries.length) {
        throw new SyncValidationError("收藏取链字段仅支持合法的 QQ 歌曲标识");
      }
    } else if (isTrackOfSource(change, p, "kg-lite")) {
      const sanitized = sanitizeKgLiteExtra(fields) ?? {};
      if (Object.entries(fields).some(([key, value]) => typeof value !== "string" || sanitized[key] !== value)) {
        throw new SyncValidationError("收藏取链字段仅支持合法的酷狗概念版专辑标识");
      }
    } else {
      throw new SyncValidationError("收藏取链字段与歌曲音源或同步标识不匹配");
    }
  }
  if (change.itemType === "playlist_track" && p.sortOrder !== undefined && p.sortOrder !== null
    && (typeof p.sortOrder !== "number" || !Number.isSafeInteger(p.sortOrder) || p.sortOrder < 0))
    throw new SyncValidationError("sortOrder 必须是非负安全整数或 null");
  if (change.itemType === "user_playlist") {
    if (p.coverPreset !== undefined && p.coverPreset !== null
      && (typeof p.coverPreset !== "string" || !identifier.test(p.coverPreset)))
      throw new SyncValidationError("coverPreset 必须是 1～128 字符的稳定标识或 null");
    if (p.coverResource !== undefined && p.coverResource !== null) {
      const resource = p.coverResource as Payload;
      if (typeof resource !== "object" || Array.isArray(resource) || Object.keys(resource).length !== 1
        || typeof resource.resourceId !== "string" || !identifier.test(resource.resourceId))
        throw new SyncValidationError("coverResource 仅允许 1～128 字符的 resourceId 或 null");
    }
  }
  const localKey = change.itemType === "playlist_track" && change.itemKey.includes("|local:");
  if (p.source !== "local" && !localKey) return;
  // 自建歌单本身 source=local 是历史合法 DTO，不属于本地歌曲占位。
  if (change.itemType === "user_playlist" || change.itemType === "favorite_playlist") return;
  if (change.itemType !== "playlist_track" || p.source !== "local" || typeof p.id !== "string"
    || !localId.test(p.id) || p.urlParam !== p.id || !playlistId(change.itemKey)
    || change.itemKey !== `${playlistId(change.itemKey)}|local:${p.id}`)
    throw new SyncValidationError("LOCAL 仅允许自建歌单内稳定 UUID 占位");
  for (const [field, value] of Object.entries(p)) {
    if (!localFields.has(field)) throw new SyncValidationError(`LOCAL 不允许字段 ${field}`);
    if (["name", "singer", "album"].includes(field)
      && (typeof value !== "string" || value.length > 512 || containsPrivateLocation(value)))
      throw new SyncValidationError(`LOCAL ${field} 必须是无路径的公开文本`);
  }
  if (p.duration !== undefined && (typeof p.duration !== "number" || !Number.isFinite(p.duration) || p.duration < 0))
    throw new SyncValidationError("LOCAL duration 必须是非负有限数值");
  if (p.durationMs !== undefined && (typeof p.durationMs !== "number" || !Number.isFinite(p.durationMs) || p.durationMs < 0))
    throw new SyncValidationError("LOCAL durationMs 必须是非负有限毫秒数");
  if (p.cover !== undefined && p.cover !== "") {
    try {
      if (typeof p.cover !== "string" || p.cover.length > 2048) throw new Error();
      const url = new URL(p.cover);
      const publicSizes = new Set(["param", "thumbnail", "w", "h", "width", "height", "size", "quality", "q"]);
      if ([...url.searchParams].some(([name, value]) => !publicSizes.has(name)
        || !/^\d{1,5}(?:[xy_*]\d{1,5})?!?$/.test(value))) throw new Error();
      if (url.protocol !== "https:" || url.username || url.password || url.hash
        || !url.hostname.includes(".") || /^(localhost|127\.|10\.|192\.168\.|169\.254\.|172\.(1[6-9]|2\d|3[01])\.)/i.test(url.hostname)
        || url.hostname.endsWith(".local") || url.hostname.endsWith(".localhost")) throw new Error();
    } catch { throw new SyncValidationError("LOCAL cover 必须是无凭据的公共 HTTPS URL（仅允许公开尺寸参数）或空字符串"); }
  }
}
