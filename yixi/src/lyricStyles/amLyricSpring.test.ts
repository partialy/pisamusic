import { describe, expect, it } from "vitest";
import {
  AnalyticSpring,
  LyricViewportLayoutEngine,
  POS_Y_SPRING_PARAMS,
} from "./amLyricSpring";

describe("AnalyticSpring", () => {
  it("欠阻尼与临界阻尼均可收敛至目标位置并标记静止", () => {
    const spring = new AnalyticSpring(0, POS_Y_SPRING_PARAMS);
    spring.setTargetPosition(240);
    expect(spring.isSettled()).toBe(false);

    for (let i = 0; i < 200 && !spring.isSettled(); i++) {
      spring.update(0.016);
    }
    expect(spring.isSettled()).toBe(true);
    expect(spring.getCurrentPosition()).toBe(240);
    expect(spring.getCurrentVelocity()).toBe(0);

    const soft = new AnalyticSpring(0, { mass: 1, stiffness: 120, damping: 22, soft: true });
    soft.setTargetPosition(100);
    for (let i = 0; i < 200 && !soft.isSettled(); i++) {
      soft.update(0.016);
    }
    expect(soft.isSettled()).toBe(true);
    expect(soft.getCurrentPosition()).toBe(100);
  });

  it("连续换目标保留瞬时位置与速度，不发生突跳", () => {
    const spring = new AnalyticSpring(0, POS_Y_SPRING_PARAMS);
    spring.setTargetPosition(120);
    spring.update(0.08);
    const posBefore = spring.getCurrentPosition();
    const velBefore = spring.getCurrentVelocity();
    expect(velBefore).toBeGreaterThan(0);

    spring.setTargetPosition(240);
    expect(spring.getCurrentPosition()).toBeCloseTo(posBefore, 4);
    expect(spring.getCurrentVelocity()).toBeCloseTo(velBefore, 4);
  });

  it("延迟队列在到达延迟时间前保持原位", () => {
    const spring = new AnalyticSpring(10, POS_Y_SPRING_PARAMS);
    spring.setTargetPosition(110, 0.1);
    spring.update(0.05);
    expect(spring.getCurrentPosition()).toBe(10);
    expect(spring.isSettled()).toBe(false);

    spring.update(0.06);
    expect(spring.getCurrentPosition()).toBeGreaterThan(10);
  });
});

describe("LyricViewportLayoutEngine", () => {
  it("基于缓存行高排版并对齐当前行，下方行带波浪延迟且静止后 isActive 为 false", () => {
    const engine = new LyricViewportLayoutEngine(16);
    engine.setHeights([60, 60, 60, 60, 60, 60]);
    engine.calcLayout({
      viewportHeight: 400,
      alignPosition: 0.5,
      alignAnchor: "center",
      targetIndex: 1,
      activeIndex: 1,
      scrollOffset: 0,
      isUserScrolling: false,
      enableScale: true,
      force: true,
    });
    expect(engine.isActive).toBe(false);
    expect(engine.getRowSnapshot(1).y).toBe(170);
    expect(engine.getRowSnapshot(1).scale).toBe(1);
    expect(engine.getRowSnapshot(2).scale).toBe(0.95);

    engine.calcLayout({
      viewportHeight: 400,
      alignPosition: 0.5,
      alignAnchor: "center",
      targetIndex: 2,
      activeIndex: 2,
      scrollOffset: 0,
      isUserScrolling: false,
      enableScale: true,
      force: false,
    });
    expect(engine.isActive).toBe(true);

    // 推进 40ms，焦点行已开始上移，更靠下的行因波浪延迟尚未大幅移动
    engine.step(0.04);
    const movedFocus = 246 - engine.getRowSnapshot(2).y;
    const movedLater = 474 - engine.getRowSnapshot(5).y;
    expect(movedFocus).toBeGreaterThan(0);
    expect(movedFocus).toBeGreaterThan(movedLater);

    for (let i = 0; i < 240 && engine.isActive; i++) {
      engine.step(0.016);
    }
    expect(engine.isActive).toBe(false);
    expect(engine.getRowSnapshot(2).y).toBe(170);
    expect(engine.getRowSnapshot(2).scale).toBe(1);
  });

  it("视口裁剪与滚轮边界工作正常", () => {
    const engine = new LyricViewportLayoutEngine(10);
    engine.setHeights(Array.from({ length: 30 }, () => 50));
    engine.calcLayout({
      viewportHeight: 300,
      alignPosition: 0.5,
      alignAnchor: "center",
      targetIndex: 0,
      activeIndex: 0,
      scrollOffset: 0,
      isUserScrolling: false,
      enableScale: true,
      force: true,
    });
    expect(engine.getRowSnapshot(0).visible).toBe(true);
    expect(engine.getRowSnapshot(29).visible).toBe(false);

    const [min, max] = engine.getScrollBoundary();
    expect(min).toBe(0);
    expect(max).toBe(29 * 60);
    expect(engine.clampScrollOffset(-50)).toBe(0);
    expect(engine.clampScrollOffset(9999)).toBe(max);
  });

  it("间奏点存在时将其作为焦点对齐并推开下方行", () => {
    const engine = new LyricViewportLayoutEngine(16);
    engine.setHeights([60, 60, 60]);
    engine.calcLayout({
      viewportHeight: 400,
      alignPosition: 0.5,
      alignAnchor: "center",
      targetIndex: 1,
      activeIndex: -1,
      scrollOffset: 0,
      isUserScrolling: false,
      enableScale: true,
      interlude: { nextLineIndex: 1, height: 48 },
      force: true,
    });
    const dots = engine.getInterludeSnapshot();
    expect(dots.visible).toBe(true);
    expect(dots.y).toBe(176); // 400 * 0.5 - 48 * 0.5
    expect(engine.getRowSnapshot(1).y).toBe(176 + 48 + 16);
  });
});
