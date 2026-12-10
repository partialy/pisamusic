import { describe, expect, it } from "vitest";
import { RenderPerfMonitor } from "./renderPerfMonitor";

describe("RenderPerfMonitor", () => {
  it("does not record anything while disabled", () => {
    const monitor = new RenderPerfMonitor();
    expect(monitor.isEnabled).toBe(false);
    monitor.record("mp-backdrop", "主播放器背景", "main-player", 3.5);
    const snap = monitor.flushSnapshot(1000);
    expect(snap.items).toHaveLength(0);
    expect(snap.totalMsPerSec).toBe(0);
  });

  it("aggregates fps, avgMs, maxMs, msPerSec and sorts descending by cost", () => {
    const monitor = new RenderPerfMonitor();
    monitor.setEnabled(true, 1000);

    // 60 calls in 500ms => 120 FPS, 2ms avg => 240 ms/s
    for (let i = 0; i < 60; i++) {
      monitor.record("mp-spectrum", "主播放器频谱", "main-player", i === 0 ? 5 : 2);
    }
    // 30 calls in 500ms => 60 FPS, 1ms avg => 60 ms/s
    for (let i = 0; i < 30; i++) {
      monitor.record("bar-karaoke", "底栏卡拉OK", "mini-bar", 1);
    }

    const snap = monitor.flushSnapshot(1500);
    expect(snap.windowMs).toBe(500);
    expect(snap.items).toHaveLength(2);
    expect(snap.items[0].id).toBe("mp-spectrum");
    expect(snap.items[0].fps).toBe(120);
    expect(snap.items[0].maxMs).toBe(5);
    expect(snap.items[0].msPerSec).toBeCloseTo(246, 0);
    expect(snap.items[1].id).toBe("bar-karaoke");
    expect(snap.items[1].fps).toBe(60);
    expect(snap.items[1].msPerSec).toBeCloseTo(60, 0);
    expect(snap.items[0].sharePercent + snap.items[1].sharePercent).toBeCloseTo(100, 0);

    // Subsequent flush without new records is empty
    const next = monitor.flushSnapshot(2000);
    expect(next.items).toHaveLength(0);
  });
});
