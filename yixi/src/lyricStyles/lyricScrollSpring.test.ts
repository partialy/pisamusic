import { describe, expect, it } from "vitest";
import { LyricScrollCascade } from "./lyricScrollSpring";

function createLayout() {
  const rows = Array.from({ length: 12 }, (_, index) => ({
    offsetTop: index * 60,
    offsetHeight: 50,
    style: { translate: "" },
  }));
  const viewport = { clientHeight: 240, scrollTop: 120 };
  const wrapper = { children: rows } as unknown as HTMLElement;
  const viewportElement = viewport as HTMLElement;
  const cascade = new LyricScrollCascade();
  cascade.align(wrapper, viewportElement, 120, true, rows[2] as unknown as HTMLElement);

  const position = (index: number) =>
    rows[index].offsetTop - viewport.scrollTop + (parseFloat(rows[index].style.translate.split(" ")[1]) || 0);

  return { rows, viewport, wrapper, viewportElement, cascade, position };
}

describe("歌词 V2 耦合弹簧链与上方挤压滚动", () => {
  it("焦点行领跑，下方呈耦合波浪滞后，上方形成挤压波且不重叠", () => {
    const { rows, wrapper, viewportElement, cascade, position } = createLayout();
    cascade.align(wrapper, viewportElement, 180, false, rows[3] as unknown as HTMLElement);
    expect([position(1), position(2), position(3), position(4), position(5)]).toEqual([
      -60, 0, 60, 120, 180,
    ]);

    for (let f = 0; f < 6; f++) cascade.step(16);

    // 焦点行 3 领跑：上方行 2/1/0 依次向上挤压，且间距不小于原行距 60 * 0.72 = 43.2px
    const gap23 = position(3) - position(2);
    const gap12 = position(2) - position(1);
    expect(gap23).toBeGreaterThanOrEqual(43.1);
    expect(gap12).toBeGreaterThanOrEqual(43.1);
    expect(position(3)).toBeLessThan(60);

    // 下方待唱行 4/5/6 相比目标位依次滞后（行 4 移动最多，行 5 次之，行 6 最少）
    const moved3 = 60 - position(3);
    const moved4 = 120 - position(4);
    const moved5 = 180 - position(5);
    const moved6 = 240 - position(6);
    expect(moved3).toBeGreaterThan(moved4);
    expect(moved4).toBeGreaterThan(moved5);
    expect(moved5).toBeGreaterThan(moved6);

    for (let frame = 0; frame < 300 && cascade.isActive; frame++) cascade.step(16);
    expect(cascade.isActive).toBe(false);
    expect([position(2), position(3), position(4)]).toEqual([-60, 0, 60]);
    expect(rows.every((row) => row.style.translate === "")).toBe(true);
  });

  it("连续快速换行保留瞬时位置与推进方向，上方全程不重叠", () => {
    const { rows, wrapper, viewportElement, cascade, position } = createLayout();

    for (let targetIdx = 3; targetIdx <= 5; targetIdx++) {
      const beforeFocus = position(targetIdx);
      cascade.align(
        wrapper,
        viewportElement,
        targetIdx * 60,
        false,
        rows[targetIdx] as unknown as HTMLElement,
      );
      expect(position(targetIdx)).toBeCloseTo(beforeFocus, 1);

      for (let f = 0; f < 22; f++) {
        cascade.step(16);
        for (let i = 0; i < targetIdx; i++) {
          const gap = position(i + 1) - position(i);
          expect(gap).toBeGreaterThanOrEqual(43.1);
        }
      }
    }

    for (let frame = 0; frame < 360 && cascade.isActive; frame++) {
      cascade.step(16);
      for (let i = 0; i < 5; i++) {
        expect(position(i + 1) - position(i)).toBeGreaterThanOrEqual(43.1);
      }
    }
    expect(cascade.isActive).toBe(false);
    expect(position(5)).toBeCloseTo(0, 1);
  });

  it("手动接管时保持锚点行的可见位置并清空 translate", () => {
    const { rows, wrapper, viewportElement, cascade, position } = createLayout();
    cascade.align(wrapper, viewportElement, 180, false, rows[3] as unknown as HTMLElement);
    for (let f = 0; f < 4; f++) cascade.step(16);
    const before = position(3);
    cascade.interrupt(viewportElement, rows[3] as unknown as HTMLElement);
    expect(position(3)).toBeCloseTo(before, 1);
    expect(cascade.isActive).toBe(false);
    expect(rows.every((row) => row.style.translate === "")).toBe(true);
  });

  it("直接跳转会立即对齐并清除行位移", () => {
    const { rows, viewport, wrapper, viewportElement, cascade } = createLayout();
    cascade.align(wrapper, viewportElement, 180, false, rows[3] as unknown as HTMLElement);
    cascade.step(32);
    cascade.align(wrapper, viewportElement, 420, true, rows[7] as unknown as HTMLElement);
    expect(viewport.scrollTop).toBe(420);
    expect(cascade.isActive).toBe(false);
    expect(rows.every((row) => row.style.translate === "")).toBe(true);
  });
});
