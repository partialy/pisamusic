import { createHash } from "node:crypto";
import { getCachedBootstrapSync } from "../system/systemClient";
import {
  getKuwoRouteConfig,
  getMusicServiceBaseUrl,
  isTrialMusicSource,
} from "../../src/musicQuality/musicSourceRuntime";
import type { MediaCacheTrack } from "./types";

export function createMediaCacheKey(track: MediaCacheTrack) {
  const identity = getMediaCacheIdentity(track);
  const fingerprint = getMediaCacheRouteFingerprint(identity.source);
  return createHash("sha256")
    .update(JSON.stringify(fingerprint ? { ...identity, route: fingerprint } : identity))
    .digest("hex");
}

export function getMediaCacheIdentity(track: MediaCacheTrack) {
  const source = normalizeLowerRequiredString(track.source, "歌曲来源");
  const songId = normalizePreserveCaseRequiredString(track.urlParam || track.id, "歌曲 ID");
  const qualityKey = normalizeOptionalLowerString(track.qualityKey) || "default";
  return { source, songId, qualityKey };
}

function getMediaCacheRouteFingerprint(source: string): string {
  const bootstrap = getCachedBootstrapSync();
  if (!bootstrap?.musicSources && source !== "kw") return "";
  if (source === "kw") {
    const kuwo = getKuwoRouteConfig(bootstrap);
    if (kuwo.playbackRoute === "legacy") return "kw:legacy";
    const base = getMusicServiceBaseUrl("kw", bootstrap) || "";
    return `kw:${kuwo.playbackRoute}:${base}`;
  }
  if (isTrialMusicSource(source)) {
    return `${source}:${getMusicServiceBaseUrl(source, bootstrap) || ""}`;
  }
  return "";
}

function normalizeLowerRequiredString(value: unknown, field: string) {
  const normalized = normalizeOptionalLowerString(value);
  if (!normalized) throw new Error(`${field} 不能为空`);
  return normalized;
}

function normalizePreserveCaseRequiredString(value: unknown, field: string) {
  const normalized = typeof value === "string"
    ? value.trim()
    : typeof value === "number" && Number.isFinite(value)
      ? String(value)
      : "";
  if (!normalized) throw new Error(`${field} 不能为空`);
  return normalized;
}

function normalizeOptionalLowerString(value: unknown) {
  if (typeof value === "string") return value.trim().toLowerCase();
  if (typeof value === "number" && Number.isFinite(value)) return String(value);
  return "";
}
