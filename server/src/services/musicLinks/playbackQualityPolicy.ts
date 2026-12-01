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

export function normalizePlaybackQuality(
  request: MusicLinkRequest, vip: boolean, count: number,
  catalog: readonly MusicQualityTier[] = MUSIC_QUALITY_CATALOG[request.source],
): { request: MusicLinkRequest; quality: string | undefined } {
  const { source, variant, value } = request;
  const originalKey = value ? (source === "wy" ? "wy-" + variant : source) + ":" + value : undefined;
  if (vip || source === "cloud") return { request, quality: originalKey };
  const allowed = allowedPlaybackTiers(source, catalog, count);
  if (!allowed.length) throw new MusicLinkError(403, "当前音源暂无可用播放音质");
  let key = originalKey;
  if (source === "wy" && variant === "br") {
    const br = Number(value);
    key = "wy-level:" + (br <= 128000 ? "standard" : br <= 192000 ? "higher" : br <= 320000 ? "exhigh" : "lossless");
  }
  const tier = allowed.find(item => item.key === key) ?? allowed[0];
  return {
    request: { ...request, variant: source === "wy" ? "level" : "quality", value: tier.value },
    quality: tier.key,
  };
}
