import { isAllSongSource, type OnlineMusicSource } from "../../src/musicQuality/musicSourceRuntime";

const SOURCE_TAG_IDS = new Set(["pm-info", "txxx:pm-info", "----:cn.partialy.pm:pm-info"]);
const QUALITY_TAG_IDS = new Set(["pm-quality", "txxx:pm-quality", "----:cn.partialy.pm:pm-quality"]);
const VALID_PM_QUALITIES = new Set([
  "dsd", "32bit", "192k", "96k", "dolby", "hires", "24bit", "sq", "hq", "mp3", "aac", "ogg", "opus",
]);

export type LocalSourceTagResult =
  | { state: "absent" }
  | { state: "invalid" }
  | { state: "present"; key: string; source: OnlineMusicSource; id: string };

function isValidOnlineSongId(source: OnlineMusicSource, songId: string): boolean {
  if (source === "kg" || source === "kg-lite") return /^[a-f0-9]{32}$/i.test(songId);
  if (source === "wy") return /^[1-9][0-9]{0,18}$/.test(songId);
  if (source === "qq") {
    return /^[A-Za-z0-9]{1,32}$/.test(songId) && (!/^\d+$/.test(songId) || /^[1-9][0-9]{0,18}$/.test(songId));
  }
  if (source === "cloud") return /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(songId);
  return /^[A-Za-z0-9][A-Za-z0-9_.:=|-]{0,255}$/.test(songId);
}

function parseOnlineSongIdentity(source: unknown, id: unknown): { key: string; source: OnlineMusicSource; id: string } | undefined {
  if (typeof source !== "string" || typeof id !== "string") return undefined;
  const value = source.trim().toLowerCase();
  const normalizedSource = value === "kgl" ? "kg-lite" : value;
  const rawId = id.trim();
  if (!isAllSongSource(normalizedSource) || normalizedSource === "local" || !rawId || rawId.length > 1024 ||
      /[\x00-\x1f\x7f-\x9f]/.test(rawId) || /^pc:(kg|wy):/.test(rawId)) return undefined;
  if (!isValidOnlineSongId(normalizedSource, rawId)) return undefined;
  const normalizedId = normalizedSource === "kg" || normalizedSource === "kg-lite" ? rawId.toLowerCase() : rawId;
  return { key: `${normalizedSource}:${normalizedId}`, source: normalizedSource, id: normalizedId };
}

export function onlineSongKey(source: unknown, id: unknown): string | undefined {
  return parseOnlineSongIdentity(source, id)?.key;
}

/** 读取 pm-info 三态：缺失可回退下载记录，失效或冲突严禁回退。 */
export function readLocalSourceTag(native: Record<string, { id: string; value: unknown }[]>): LocalSourceTagResult {
  const tags = Object.values(native).flat().filter(tag => SOURCE_TAG_IDS.has(tag.id.toLowerCase()));
  if (!tags.length) return { state: "absent" };
  const parsed = new Map<string, { key: string; source: OnlineMusicSource; id: string }>();
  for (const tag of tags) {
    if (typeof tag.value !== "string") return { state: "invalid" };
    const separator = tag.value.indexOf(":");
    if (separator < 0) return { state: "invalid" };
    const identity = parseOnlineSongIdentity(tag.value.slice(0, separator), tag.value.slice(separator + 1));
    if (!identity) return { state: "invalid" };
    parsed.set(identity.key, identity);
  }
  if (parsed.size !== 1) return { state: "invalid" };
  const identity = parsed.values().next().value!;
  return { state: "present", ...identity };
}

export function readLocalSourceKey(native: Record<string, { id: string; value: unknown }[]>): string | undefined {
  const tag = readLocalSourceTag(native);
  return tag.state === "present" ? tag.key : undefined;
}

export function normalizePmQuality(raw: unknown): string | undefined {
  if (typeof raw !== "string") return undefined;
  const v = raw.trim().toLowerCase();
  if (!v) return undefined;
  if (v === "lossless" || v === "flac") return "sq";
  if (v === "spatial" || v === "atmos") return "dolby";
  if (v === "master") return "96k";
  return VALID_PM_QUALITIES.has(v) ? v : undefined;
}

export function readLocalQualityTag(native: Record<string, { id: string; value: unknown }[]>): string | undefined {
  const tags = Object.values(native).flat().filter(tag => QUALITY_TAG_IDS.has(tag.id.toLowerCase()));
  for (const tag of tags) {
    const normalized = normalizePmQuality(tag.value);
    if (normalized) return normalized;
  }
  return undefined;
}
