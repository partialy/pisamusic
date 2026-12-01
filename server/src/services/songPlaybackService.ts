import { configManager } from "../config/configManager";
import { SongPlaybackStore } from "../db/songPlaybackStore";
import type { resolveDeviceCaller } from "../middleware/resolveDeviceCaller";
import { extractMediaUrl } from "./musicLinks/service";
import type { MusicLinkTrace } from "./musicLinks/trace";
import type { LinkSource, MusicLinkResponse } from "./musicLinks/types";

export const DEFAULT_GUEST_PLAYBACK_MESSAGE = "登录后可无限畅听，游客仅能播放{limit}首。";
export function getGuestPlaybackPolicy() {
  return {
    guestTotalLimit: configManager.get("songPlayback.guestTotalLimit", 5),
    guestLimitMessage: configManager.get("songPlayback.guestLimitMessage", DEFAULT_GUEST_PLAYBACK_MESSAGE),
  };
}
export class GuestPlaybackQuotaError extends Error {
  constructor(public readonly status: number, message: string, public readonly data: { reason: string; limit: number; used: number; remaining: number }) { super(message); }
}
export async function resolvePlaybackWithQuota<T extends MusicLinkResponse>(
  identity: NonNullable<Awaited<ReturnType<typeof resolveDeviceCaller>>>, source: LinkSource, resolve: () => Promise<T>, trace?: MusicLinkTrace,
): Promise<T> {
  const policy = getGuestPlaybackPolicy();
  const limit = policy.guestTotalLimit;
  if (identity.user || limit < 0) { trace?.add("quota",{status:"bypassed",reason:identity.user?"logged_in":"unlimited"}); return resolve(); }
  const store = new SongPlaybackStore();
  const { used, reservation } = await store.reserve(identity.deviceIdentity, limit);
  if (!reservation) {
    const exhausted = used >= limit;
    trace?.add("quota",{status:"rejected",limit,used,reason:exhausted?"exhausted":"busy"});
    throw new GuestPlaybackQuotaError(exhausted ? 403 : 409,
      exhausted ? policy.guestLimitMessage.split("{limit}").join(String(limit)) : "播放次数暂被占用，请稍后重试",
      { reason: exhausted ? "GUEST_PLAYBACK_QUOTA_EXCEEDED" : "GUEST_PLAYBACK_QUOTA_BUSY", limit, used, remaining: 0 });
  }
  trace?.add("quota",{status:"reserved",limit,used});
  try {
    const result = await resolve();
    if (result.status >= 200 && result.status < 300 && extractMediaUrl(source, result.body)) {
      if (!await store.commit(reservation)) throw new GuestPlaybackQuotaError(409, "播放请求已超时，请重试", { reason: "GUEST_PLAYBACK_QUOTA_BUSY", limit, used, remaining: 0 });
      trace?.add("quota",{status:"committed",limit});
    } else {
      await store.release(reservation);
      trace?.add("quota",{status:"released"});
    }
    return result;
  } catch (error) {
    await store.release(reservation).catch(() => {});
    trace?.add("quota",{status:"release_attempted"});
    throw error;
  }
}
