import { SystemPayloadError } from "../system/systemClient";
export type GuestPlaybackQuotaFailure = { reason: "GUEST_PLAYBACK_QUOTA_EXCEEDED" | "GUEST_PLAYBACK_QUOTA_BUSY"; message: string };
export function getGuestPlaybackQuota(error: unknown): GuestPlaybackQuotaFailure | null {
  if (!(error instanceof SystemPayloadError) || ![403, 409].includes(error.status)) return null;
  const data = error.data as { reason?: string } | undefined;
  if (data?.reason !== "GUEST_PLAYBACK_QUOTA_EXCEEDED" && data?.reason !== "GUEST_PLAYBACK_QUOTA_BUSY") return null;
  return { reason: data.reason, message: error.message };
}
