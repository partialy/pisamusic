import {
  DEFAULT_WY_REAL_IP,
  MAX_NON_VIP_QUALITY_COUNT,
  type PlaybackQualityPolicy,
} from "../../config/playbackQualityPolicy";
import type { MusicQualityTier } from "../../config/musicQualityCatalog";
import { MUSIC_QUALITY_CATALOG } from "../../config/musicQualityCatalog";
import { MusicLinkError, type MusicLinkRequest, type LinkSource } from "./types";

export function allowedPlaybackTiers(source: LinkSource, catalog: readonly MusicQualityTier[], count: number): MusicQualityTier[] {
  const seen = new Set<string>();
  const prefix = source === "wy" ? "wy-level:" : source + ":";
  return catalog.filter(tier => {
    if (!tier.key.startsWith(prefix) || tier.key !== prefix + tier.value ||
        !/^[a-z0-9_]{1,32}$/.test(tier.value) || !tier.label.trim() ||
        (source === "soda" && tier.value === "preview") || seen.has(tier.key)) return false;
    seen.add(tier.key);
    return true;
  }).slice(0, count);
}

export function isPlaybackVip(user: { vip: boolean; vipExpiresAt: number | null } | null, now = Date.now()): boolean {
  return Boolean(user?.vip && (user.vipExpiresAt ?? 0) > now);
}

function resolvePolicy(policy: PlaybackQualityPolicy | number): PlaybackQualityPolicy {
  if (typeof policy === "number") {
    return { nonVipQualityCount: policy, lowestQualityRouteEnabled: false, wyRealIp: DEFAULT_WY_REAL_IP };
  }
  return policy;
}

function withUnifiedWyRealIp(request: MusicLinkRequest, wyRealIp: string | undefined): MusicLinkRequest {
  if (request.source !== "wy") {
    return request.realIp === undefined ? request : { ...request, realIp: undefined };
  }
  return { ...request, realIp: wyRealIp };
}

export function normalizePlaybackQuality(
  request: MusicLinkRequest,
  vip: boolean,
  policyInput: PlaybackQualityPolicy | number,
  catalog: readonly MusicQualityTier[] = MUSIC_QUALITY_CATALOG[request.source],
): { request: MusicLinkRequest; quality: string | undefined; routedToLowest: boolean } {
  const policy = resolvePolicy(policyInput);
  const { source, variant, value } = request;
  const wyRealIp = source === "wy" ? policy.wyRealIp.trim() || undefined : undefined;
  const originalKey = value ? (source === "wy" ? "wy-" + variant : source) + ":" + value : undefined;

  if (source === "cloud") {
    return { request, quality: originalKey ?? "cloud:default", routedToLowest: false };
  }

  if (!vip && policy.lowestQualityRouteEnabled) {
    const lowest = allowedPlaybackTiers(source, catalog, 1)[0];
    if (!lowest) throw new MusicLinkError(403, "当前音源暂无可用播放音质");
    return {
      request: withUnifiedWyRealIp({ ...request, variant: source === "wy" ? "level" : "quality", value: lowest.value }, wyRealIp),
      quality: lowest.key,
      routedToLowest: true,
    };
  }

  if (!value) {
    const lowest = allowedPlaybackTiers(source, catalog, 1)[0];
    if (!lowest) throw new MusicLinkError(403, "当前音源暂无可用播放音质");
    return {
      request: withUnifiedWyRealIp({ ...request, variant: source === "wy" ? "level" : "quality", value: lowest.value }, wyRealIp),
      quality: lowest.key,
      routedToLowest: false,
    };
  }
  return {
    request: withUnifiedWyRealIp(request, wyRealIp),
    quality: originalKey,
    routedToLowest: false,
  };
}
