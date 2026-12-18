import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const state = vi.hoisted(() => ({
  appReady: true,
  cursor: { x: 200, y: 200 },
}));

vi.mock("electron", () => ({
  app: {
    isReady: () => state.appReady,
  },
  BrowserWindow: class {},
  screen: {
    getCursorScreenPoint: () => state.cursor,
  },
}));

import { PlayerControlsActivityTracker } from "./playerControlsActivityTracker";
import { PLAYER_CONTROLS_SAMPLE_MS } from "./playerControlsActivityRules";

describe("PlayerControlsActivityTracker suspension", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("stops 100ms sampling interval while suspended and resumes cleanly", () => {
    const sent: unknown[] = [];
    const fakeWin = {
      isDestroyed: () => false,
      isVisible: () => true,
      isMinimized: () => false,
      getBounds: () => ({ x: 0, y: 0, width: 1200, height: 800 }),
    } as any;
    const fakeSender = {
      id: 1,
      isDestroyed: () => false,
      send: (_channel: string, payload: unknown) => {
        sent.push(payload);
      },
    } as any;

    const tracker = new PlayerControlsActivityTracker(() => fakeWin);
    tracker.start(fakeSender);
    expect(sent).toHaveLength(1);

    // 挂起后不再发生 100ms 采样（移出窗口也不会发送隐藏事件）
    tracker.setSuspended(true);
    state.cursor = { x: 5000, y: 5000 };
    vi.advanceTimersByTime(PLAYER_CONTROLS_SAMPLE_MS * 10);
    expect(sent).toHaveLength(1);

    // 恢复后立即重新开始采样并感知新光标位置
    tracker.setSuspended(false);
    expect(sent).toHaveLength(2);
    expect(sent[1]).toMatchObject({ visible: false, reason: "pointer-left-window" });

    tracker.dispose();
  });
});
