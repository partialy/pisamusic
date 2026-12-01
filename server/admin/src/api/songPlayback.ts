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
