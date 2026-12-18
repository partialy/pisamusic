import { describe, expect, it } from "vitest";
import {
  getRelativeLuminance,
  LyricCanvasRenderer,
  type LyricRenderRuntime,
} from "./LyricCanvasRenderer";

class FakeRuntime implements LyricRenderRuntime {
  currentTime = 1000;
  private nextId = 1;
  private pendingCallbacks = new Map<number, FrameRequestCallback>();

  now(): number {
    return this.currentTime;
  }

  requestFrame(callback: FrameRequestCallback): number {
    const id = this.nextId++;
    this.pendingCallbacks.set(id, callback);
    return id;
  }

  cancelFrame(id: number): void {
    this.pendingCallbacks.delete(id);
  }

  pendingFrameCount(): number {
    return this.pendingCallbacks.size;
  }

  flushOne(advanceMs = 16): void {
    this.currentTime += advanceMs;
    const entries = Array.from(this.pendingCallbacks.entries());
    this.pendingCallbacks.clear();
    for (const [_, cb] of entries) {
      cb(this.currentTime);
    }
  }
}

function createMockCanvas(): HTMLCanvasElement {
  const canvas = {
    width: 800,
    height: 120,
    style: { width: "800px", height: "120px" },
    getContext: () => ({
      font: "",
      fillStyle: "",
      strokeStyle: "",
      lineWidth: 1,
      lineJoin: "",
      miterLimit: 1,
      globalAlpha: 1,
      textBaseline: "",
      textAlign: "",
      shadowColor: "",
      shadowBlur: 0,
      shadowOffsetX: 0,
      shadowOffsetY: 0,
      clearRect: () => {},
      beginPath: () => {},
      rect: () => {},
      clip: () => {},
      strokeText: () => {},
      fillText: () => {},
      measureText: (text: string) => ({ width: text.length * 10 }),
      save: () => {},
      restore: () => {},
      translate: () => {},
      scale: () => {},
      setTransform: () => {},
    }),
  } as unknown as HTMLCanvasElement;
  return canvas;
}

function createMockLiveRegion(): HTMLElement {
  return {
    textContent: "",
  } as unknown as HTMLElement;
}

describe("LyricCanvasRenderer", () => {
  it("calculates relative luminance correctly", () => {
    expect(getRelativeLuminance("#ffffff")).toBeCloseTo(1, 2);
    expect(getRelativeLuminance("#000000")).toBeCloseTo(0, 2);
    expect(getRelativeLuminance("#fff")).toBeCloseTo(1, 2);
  });

  it("manages RAF loop lifecycle without leaks", () => {
    const fakeRuntime = new FakeRuntime();
    const canvas = createMockCanvas();
    const live = createMockLiveRegion();
    const renderer = new LyricCanvasRenderer(canvas, live, fakeRuntime);

    renderer.setLyric({
      kind: "word",
      lines: [
        {
          text: "你好",
          startTimeMs: 0,
          endTimeMs: 2000,
          words: [{ text: "你好", startTimeMs: 0, endTimeMs: 2000 }],
        },
      ],
    });

    // Start playing
    renderer.syncClock({ positionMs: 0, isPlaying: true, discontinuity: true });
    expect(fakeRuntime.pendingFrameCount()).toBe(1);

    // Run a frame
    fakeRuntime.flushOne(16);
    expect(fakeRuntime.pendingFrameCount()).toBe(1);

    // Pause playing
    renderer.syncClock({ positionMs: 500, isPlaying: false, discontinuity: false });
    expect(fakeRuntime.pendingFrameCount()).toBe(0);

    // High-DPI resize
    renderer.resize(800, 120, 2);
    expect(canvas.width).toBe(1600);
    expect(canvas.height).toBe(240);

    // Dispose cleans up all loops
    renderer.dispose();
    expect(fakeRuntime.pendingFrameCount()).toBe(0);
  });

  it("updates live region text for accessibility", () => {
    const fakeRuntime = new FakeRuntime();
    const canvas = createMockCanvas();
    const live = createMockLiveRegion();
    const renderer = new LyricCanvasRenderer(canvas, live, fakeRuntime);

    renderer.setLyric({
      kind: "line",
      lines: [
        { text: "第一行", startTimeMs: 1000, endTimeMs: 3000, words: [] },
        { text: "第二行", startTimeMs: 3000, endTimeMs: 5000, words: [] },
      ],
    });

    renderer.syncClock({ positionMs: 1200, isPlaying: false, discontinuity: true });
    fakeRuntime.flushOne(16);
    expect(live.textContent).toBe("第一行");

    renderer.syncClock({ positionMs: 3500, isPlaying: false, discontinuity: true });
    fakeRuntime.flushOne(16);
    expect(live.textContent).toBe("第二行");
  });
});
