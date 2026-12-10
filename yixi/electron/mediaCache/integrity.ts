import { stat } from "node:fs/promises";
import { parseContentRange } from "./range";
import type { ByteRange, MediaCacheSegment } from "./types";
export type CacheableRemoteRange = { start: number; end: number; total: number };

export function cacheableRemoteRange(response: Pick<Response,"status"|"headers">, requested: ByteRange | null): CacheableRemoteRange | null {
  const rawLength = response.headers.get("content-length"), length = rawLength == null ? null : Number(rawLength);
  if (length !== null && (!Number.isSafeInteger(length) || length <= 0)) return null;
  const mime=(response.headers.get("content-type")||"").split(";")[0].trim().toLowerCase();
  if(/^(text|image|video|font|multipart)\//.test(mime)||/(json|xml|javascript|pdf|zip|gzip)/.test(mime))return null;
  const encoding = response.headers.get("content-encoding");
  if (encoding && encoding.toLowerCase() !== "identity") return null;
  if (response.status === 206) {
    const range = parseContentRange(response.headers.get("content-range"));
    if (!range || range.total === null || (length !== null && length !== range.end-range.start+1)) return null;
    if (requested && (range.start !== requested.start || (requested.end !== null && range.end > requested.end))) return null;
    return { start: range.start, end: range.end, total: range.total };
  }
  if (response.status !== 200 || length === null || response.headers.has("content-range")) return null;
  return { start:0,end:length-1,total:length };
}
export function validRemoteBodyLength(range: CacheableRemoteRange, actual: number) {
  return Number.isSafeInteger(actual) && actual > 0 && actual === range.end-range.start+1 && range.end < range.total;
}
export async function assertSegmentIntegrity(segment: Pick<MediaCacheSegment,"filePath"|"sizeBytes"|"startByte"|"endByte">) {
  const info=await stat(segment.filePath);
  if (!info.isFile() || info.size !== segment.sizeBytes || info.size !== segment.endByte-segment.startByte+1) throw new Error("缓存分片长度不一致");
}
