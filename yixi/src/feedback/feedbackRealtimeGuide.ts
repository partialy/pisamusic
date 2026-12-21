export const FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY = "pm:feedback-realtime-guide-dismissed";

export interface FeedbackRealtimeGuideContext {
  localMode: boolean;
  imEnabled: boolean;
  isAuthor: boolean;
  dismissed: boolean;
}

type StorageLike = Pick<Storage, "getItem" | "setItem" | "removeItem">;

function resolveStorage(storage?: StorageLike | null): StorageLike | null {
  if (storage !== undefined) return storage;
  if (typeof globalThis !== "undefined" && "localStorage" in globalThis && globalThis.localStorage) {
    return globalThis.localStorage;
  }
  return null;
}

export function shouldShowFeedbackRealtimeGuide(ctx: FeedbackRealtimeGuideContext): boolean {
  if (ctx.localMode) return false;
  if (!ctx.imEnabled) return false;
  if (ctx.isAuthor) return false;
  if (ctx.dismissed) return false;
  return true;
}

export function isFeedbackRealtimeGuideDismissed(storage?: StorageLike | null): boolean {
  try {
    return resolveStorage(storage)?.getItem(FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY) === "1";
  } catch {
    return false;
  }
}

export function setFeedbackRealtimeGuideDismissed(dismissed: boolean, storage?: StorageLike | null): void {
  try {
    const target = resolveStorage(storage);
    if (!target) return;
    if (dismissed) {
      target.setItem(FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY, "1");
    } else {
      target.removeItem(FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY);
    }
  } catch {
    // 忽略本地存储不可用场景
  }
}
