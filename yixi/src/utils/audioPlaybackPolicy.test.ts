import { describe, expect, it } from "vitest";
import {
  getHowlerFormatHint,
  MAX_CONSECUTIVE_PLAYBACK_FAILURES,
  PlayUrlFailureCounter,
  shouldAutoSkipPlaybackFailure,
} from "./audioPlaybackPolicy";

describe("audio playback policy", () => {
  it("为无扩展名的缓存协议提供 Howler 格式提示", () => {
    expect(getHowlerFormatHint("pisacache://media/abc")).toEqual(["mp3"]);
    expect(getHowlerFormatHint("https://example.com/song.mp3")).toBeUndefined();
  });

  it("最多尝试三首并在成功前保持熔断", () => {
    expect(shouldAutoSkipPlaybackFailure(1, 10)).toBe(true);
    expect(shouldAutoSkipPlaybackFailure(2, 10)).toBe(true);
    expect(shouldAutoSkipPlaybackFailure(MAX_CONSECUTIVE_PLAYBACK_FAILURES, 10)).toBe(false);
    expect(shouldAutoSkipPlaybackFailure(1, 2)).toBe(true);
    expect(shouldAutoSkipPlaybackFailure(2, 2)).toBe(false);
    expect(shouldAutoSkipPlaybackFailure(1, 1)).toBe(false);
  });

  it("连续取链失败前三次允许跳过，第四次停止", () => {
    const failures = new PlayUrlFailureCounter();
    expect(failures.recordFailure()).toBe(true);
    expect(failures.recordFailure()).toBe(true);
    expect(failures.recordFailure()).toBe(true);
    expect(failures.recordFailure()).toBe(false);
    expect(failures.recordFailure()).toBe(false);
  });

  it("取链成功后清零，之后再次失败重新允许三次跳过", () => {
    const failures = new PlayUrlFailureCounter();
    failures.recordFailure();
    failures.recordFailure();
    failures.reset();
    expect(failures.recordFailure()).toBe(true);
    expect(failures.recordFailure()).toBe(true);
    expect(failures.recordFailure()).toBe(true);
    expect(failures.recordFailure()).toBe(false);
    failures.reset();
    expect(failures.recordFailure()).toBe(true);
  });
});
