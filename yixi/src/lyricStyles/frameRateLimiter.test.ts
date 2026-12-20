import { describe, expect, it } from "vitest";
import { FrameRateLimiter } from "../utils/frameRateLimiter";

describe("FrameRateLimiter", () => {
  it("144Hz 显示器下 120 FPS 目标不会误放行成 144 FPS", () => {
    const limiter = new FrameRateLimiter(120);
    const frameStep = 1000 / 144;
    let drawn = 0;
    for (let i = 0; i < 144; i++) {
      if (limiter.shouldDraw(i * frameStep)) drawn++;
    }
    // 144Hz 实际能绘制约 72~120 帧，绝不能跑到 143/144 帧
    expect(drawn).toBeLessThanOrEqual(120);
    expect(drawn).toBeGreaterThanOrEqual(70);
  });

  it("60Hz 显示器下 60 FPS 目标不会因轻微抖动掉成 30 FPS", () => {
    const limiter = new FrameRateLimiter(60);
    let drawn = 0;
    let t = 0;
    for (let i = 0; i < 60; i++) {
      if (limiter.shouldDraw(t)) drawn++;
      // 模拟 15.8~17.2ms 轻微抖动
      t += i % 2 === 0 ? 15.8 : 17.2;
    }
    expect(drawn).toBe(60);
  });

  it("0 FPS 表示无限制，每帧都绘制", () => {
    const limiter = new FrameRateLimiter(0);
    let drawn = 0;
    for (let i = 0; i < 10; i++) {
      if (limiter.shouldDraw(i * 4)) drawn++;
    }
    expect(drawn).toBe(10);
  });
});
