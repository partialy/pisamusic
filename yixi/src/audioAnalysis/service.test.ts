import { afterEach, describe, expect, it, vi } from "vitest";
import { AudioAnalysisService, type AnalysisSnapshot } from "./service";
vi.mock("./pcm.worklet.js?url&no-inline", () => ({ default: "tap.js" }));
class FakeNode {
  connect = vi.fn();
  disconnect = vi.fn();
  fftSize = 2048;
  getFloatTimeDomainData = vi.fn((data: Float32Array) => data.fill(.25));
}
class FakeContext extends EventTarget {
  sampleRate = 48000;
  currentTime = 0;
  state = "running";
  destination = new FakeNode();
  audioWorklet = undefined;
  analyser = new FakeNode();
  createAnalyser = vi.fn(() => this.analyser);
}
class FakeMedia extends EventTarget {
  paused = false;
  ended = false;
  seeking = false;
  readyState = 4;
}
afterEach(() => vi.useRealTimers());
describe("采样生命周期", () => {
  it("首订阅建立旁路，最后订阅关闭释放，低功耗与暂停失效", () => {
    vi.useFakeTimers();
    const s = new AudioAnalysisService(), context = new FakeContext(), input = new FakeNode(), media = new FakeMedia();
    s.bind(context as unknown as AudioContext, input as unknown as AudioNode, media as unknown as HTMLMediaElement);
    expect(input.connect).not.toHaveBeenCalled();
    let snapshot: AnalysisSnapshot | undefined;
    const off = s.subscribe(x => snapshot = x), off2 = s.subscribe(() => {});
    expect(input.connect).toHaveBeenCalledTimes(1);
    expect(snapshot?.status.subscribers).toBe(2);
    context.currentTime += .02; vi.advanceTimersByTime(20);
    for (let i = 0; i < 3; i++) { context.currentTime += .02; vi.advanceTimersByTime(20); }
    expect(snapshot?.frame?.rms).toBeCloseTo(.25);
    off2(); expect(input.disconnect).not.toHaveBeenCalled();
    s.setLowPower(true); expect(snapshot?.frame).toBeNull(); expect(snapshot?.status.state).toBe("low-power");
    expect(input.disconnect).toHaveBeenCalledTimes(1);
    s.setLowPower(false); expect(input.connect).toHaveBeenCalledTimes(2);
    media.paused = true; media.dispatchEvent(new Event("pause"));
    expect(snapshot?.status.state).toBe("paused"); expect(snapshot?.frame).toBeNull();
    media.paused = false; media.dispatchEvent(new Event("playing"));
    expect(input.connect).toHaveBeenCalledTimes(3);
    off(); off(); expect(input.disconnect).toHaveBeenCalledTimes(3);
    s.unbind(); expect(vi.getTimerCount()).toBe(0);
  });
  it("过期异步 Worklet 初始化不接回旧图谱", async () => {
    vi.useFakeTimers();
    const s = new AudioAnalysisService(), context = new FakeContext(), input = new FakeNode(), media = new FakeMedia();
    let resolve!: () => void;
    const module = new Promise<void>(r => resolve = r);
    Object.assign(context, { audioWorklet: { addModule: () => module } });
    s.bind(context as unknown as AudioContext, input as unknown as AudioNode, media as unknown as HTMLMediaElement);
    const off = s.subscribe(() => {});
    off(); resolve(); await module; await Promise.resolve();
    expect(input.connect).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
    s.unbind();
  });

  it.each(["error", "timeout"])("bounds worker input, resets gaps and falls back on worker %s", failure => {
    vi.useFakeTimers();
    class FakeWorker {
      static current: FakeWorker;
      constructor() { FakeWorker.current = this; }
      onmessage: ((event: MessageEvent) => void) | null = null;
      onerror: (() => void) | null = null;
      onmessageerror: (() => void) | null = null;
      postMessage = vi.fn();
      terminate = vi.fn();
      reply() { this.onmessage?.({ data: { frame:null, history:[], frames:0, dropped:0, bufferSize:960, analysisMs:1 } } as MessageEvent); }
    }
    vi.stubGlobal("Worker", FakeWorker);
    try {
      const s = new AudioAnalysisService(), context = new FakeContext(), input = new FakeNode(), media = new FakeMedia();
      s.bind(context as unknown as AudioContext, input as unknown as AudioNode, media as unknown as HTMLMediaElement);
      let snapshot: AnalysisSnapshot | undefined;
      const off = s.subscribe(x => snapshot = x);
      const w = FakeWorker.current;
      expect(snapshot?.status.backend).toBe("worker");
      context.currentTime += .02; vi.advanceTimersByTime(20);
      expect(w.postMessage).toHaveBeenCalledTimes(1);
      context.currentTime += .02; vi.advanceTimersByTime(20);
      expect(w.postMessage).toHaveBeenCalledTimes(1);
      w.reply();
      context.currentTime += .02; vi.advanceTimersByTime(20);
      expect(w.postMessage).toHaveBeenCalledTimes(2);
      expect(w.postMessage.mock.calls[1][0].reset).toBe(true);
      if (failure === "error") w.onerror?.(); else vi.advanceTimersByTime(750);
      expect(w.terminate).toHaveBeenCalledTimes(1);
      expect(snapshot?.status.backend).toBe("renderer");
      expect(snapshot?.status.dropped).toBeGreaterThan(0);
      for (let i = 0; i < 4; i++) { context.currentTime += .02; vi.advanceTimersByTime(20); }
      expect(snapshot?.frame?.rms).toBeCloseTo(.25);
      off(); w.reply(); s.unbind();
      expect(vi.getTimerCount()).toBe(0);
    } finally { vi.unstubAllGlobals(); }
  });
});
