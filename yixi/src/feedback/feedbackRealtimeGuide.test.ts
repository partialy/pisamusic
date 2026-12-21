import { describe, expect, it } from "vitest";
import {
  FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY,
  isFeedbackRealtimeGuideDismissed,
  setFeedbackRealtimeGuideDismissed,
  shouldShowFeedbackRealtimeGuide,
} from "./feedbackRealtimeGuide";

function createMemoryStorage() {
  const map = new Map<string, string>();
  return {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
    removeItem: (key: string) => {
      map.delete(key);
    },
  };
}

describe("feedbackRealtimeGuide", () => {
  it("shows guide for online normal user when IM is enabled and not dismissed", () => {
    expect(
      shouldShowFeedbackRealtimeGuide({
        localMode: false,
        imEnabled: true,
        isAuthor: false,
        dismissed: false,
      }),
    ).toBe(true);
  });

  it("skips guide when offline, IM disabled, author role, or dismissed", () => {
    expect(
      shouldShowFeedbackRealtimeGuide({
        localMode: true,
        imEnabled: true,
        isAuthor: false,
        dismissed: false,
      }),
    ).toBe(false);
    expect(
      shouldShowFeedbackRealtimeGuide({
        localMode: false,
        imEnabled: false,
        isAuthor: false,
        dismissed: false,
      }),
    ).toBe(false);
    expect(
      shouldShowFeedbackRealtimeGuide({
        localMode: false,
        imEnabled: true,
        isAuthor: true,
        dismissed: false,
      }),
    ).toBe(false);
    expect(
      shouldShowFeedbackRealtimeGuide({
        localMode: false,
        imEnabled: true,
        isAuthor: false,
        dismissed: true,
      }),
    ).toBe(false);
  });

  it("persists and clears dismissed flag in storage", () => {
    const storage = createMemoryStorage();
    expect(isFeedbackRealtimeGuideDismissed(storage)).toBe(false);

    setFeedbackRealtimeGuideDismissed(true, storage);
    expect(storage.getItem(FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY)).toBe("1");
    expect(isFeedbackRealtimeGuideDismissed(storage)).toBe(true);

    setFeedbackRealtimeGuideDismissed(false, storage);
    expect(storage.getItem(FEEDBACK_REALTIME_GUIDE_DISMISSED_KEY)).toBeNull();
    expect(isFeedbackRealtimeGuideDismissed(storage)).toBe(false);
  });
});
