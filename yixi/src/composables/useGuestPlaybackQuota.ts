import { ref } from "vue";
export type GuestPlaybackQuotaFailure = { reason: "GUEST_PLAYBACK_QUOTA_EXCEEDED" | "GUEST_PLAYBACK_QUOTA_BUSY"; message: string };
export class GuestPlaybackQuotaError extends Error {
  readonly failure: GuestPlaybackQuotaFailure;
  constructor(failure: GuestPlaybackQuotaFailure) { super(failure.message); this.failure = failure; }
}
const prompt = ref("");
export function presentGuestPlaybackQuota(failure: GuestPlaybackQuotaFailure) {
  if (failure.reason === "GUEST_PLAYBACK_QUOTA_BUSY") {
    window.$message?.warning(failure.message);
    return;
  }
  if (!prompt.value) prompt.value = failure.message;
}
export function useGuestPlaybackQuota() {
  return { prompt, dismiss: () => { prompt.value = ""; } };
}
