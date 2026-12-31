import { fetchWithAuth, parseJson } from "./client";
export type GuestPlaybackPolicy = { guestTotalLimit: number; guestLimitMessage: string };
async function request(policy?: GuestPlaybackPolicy): Promise<GuestPlaybackPolicy> {
  const res = await fetchWithAuth("/api/admin/song-playback/policy", policy ? { method: "PUT", body: JSON.stringify(policy) } : undefined);
  const body = await parseJson<GuestPlaybackPolicy>(res);
  if (!res.ok || !body.success || !body.data) throw new Error(body.msg || "播放策略请求失败");
  return body.data;
}
export const fetchGuestPlaybackPolicy = () => request();
export const saveGuestPlaybackPolicy = (policy: GuestPlaybackPolicy) => request(policy);

export type PlaybackQualityPolicy = {
  nonVipQualityCount: number;
  lowestQualityRouteEnabled: boolean;
  wyRealIp: string;
};
async function qualityRequest(policy?: Partial<PlaybackQualityPolicy>): Promise<PlaybackQualityPolicy> {
  const res = await fetchWithAuth("/api/admin/song-playback/quality-policy", policy ? { method: "PUT", body: JSON.stringify(policy) } : undefined);
  const body = await parseJson<PlaybackQualityPolicy>(res);
  if (!res.ok || !body.success || !body.data) throw new Error(body.msg || "播放音质策略请求失败");
  return body.data;
}
export const fetchPlaybackQualityPolicy = () => qualityRequest();
export const savePlaybackQualityPolicy = (policy: Partial<PlaybackQualityPolicy>) =>
  qualityRequest({ wyRealIp: policy.wyRealIp });

export type PlaybackSourceFallbackMode = "prefer" | "failure";
export type PlaybackFallbackCandidateSource = "kg-lite" | "kw" | "wy" | "qq";

export type PlaybackSourceFallbackRule = {
  enabled: boolean;
  mode: PlaybackSourceFallbackMode;
  sources: PlaybackFallbackCandidateSource[];
  minMatchScore: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};

export type PlaybackSourceFallbackPolicy = {
  schemaVersion: 1;
  revision: number;
  rules: {
    kg: PlaybackSourceFallbackRule;
  };
};

async function sourceFallbackRequest(
  policy?: PlaybackSourceFallbackPolicy,
): Promise<PlaybackSourceFallbackPolicy> {
  const res = await fetchWithAuth(
    "/api/admin/song-playback/source-fallback-policy",
    policy
      ? {
          method: "PUT",
          body: JSON.stringify({ rules: policy.rules }),
        }
      : undefined,
  );
  const body = await parseJson<PlaybackSourceFallbackPolicy>(res);
  if (!res.ok || !body.success || !body.data) {
    throw new Error(body.msg || "自动换源策略请求失败");
  }
  return body.data;
}

export const fetchSourceFallbackPolicy = () => sourceFallbackRequest();
export const saveSourceFallbackPolicy = (policy: PlaybackSourceFallbackPolicy) =>
  sourceFallbackRequest(policy);
