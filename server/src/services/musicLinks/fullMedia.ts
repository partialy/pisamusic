import { objectValue } from "./adapter";
import { isKgLiteFullMedia } from "./kgLite";
import type { LinkSource } from "./types";

export function fullMusicMediaUrl(source: LinkSource, response: unknown, url: string | undefined, durationMs: number | null = null) {
  const raw = objectValue(response);
  if (!url || !URL.canParse(url)) return;
  if (source === "kg-lite") return isKgLiteFullMedia(response, url, durationMs) ? url : undefined;
  const media = new URL(url);
  if (/(?:^|\/)(?:preview|trial|free[-_]?part)(?:\/|$)/i.test(media.pathname)) return;
  if (source === "kg" && (
    raw.is_preview === true || [true, 1, "1"].includes(raw.free_part as string | number | boolean) ||
    String(raw.fail_process ?? raw.failProcess ?? "").includes("buy")
  )) return;
  if (source === "wy" && Array.isArray(raw.data)) {
    const item = raw.data.map(objectValue).find(entry => typeof entry.url === "string" && entry.url.trim() === url);
    if (!item || item.freeTrialInfo || (item.code != null && Number(item.code) !== 200)) return;
    const actualLength = Number(item.time);
    if (durationMs && actualLength > 0 && actualLength < durationMs * 0.7) return;
  }
  return url;
}
