import { describe, expect, it } from "vitest";
import { resolveSortableDrop } from "./virtualSortableDrop";

describe("虚拟列表拖拽提交", () => {
  const rows = Array.from({ length: 500 }, (_, id) => ({ id }));
  it("跨虚拟窗口使用完整列表的绝对索引", () => {
    const reordered = resolveSortableDrop(rows.slice(), rows, 4, 350)!;
    expect(reordered).toHaveLength(rows.length);
    expect(reordered[350]).toBe(rows[4]);
    expect(reordered[4]).toBe(rows[5]);
    expect(rows[4].id).toBe(4);
  });
  it("支持从尾部移到头部", () => {
    expect(resolveSortableDrop(rows.slice(), rows, 499, 0)?.[0]).toBe(rows[499]);
  });
  it("拒绝原地拖放和非法索引", () => {
    for (const [from, to] of [[0, 0], [-1, 1], [0, 500], [0.5, 2], [2, NaN]]) {
      expect(resolveSortableDrop(rows.slice(), rows, from, to)).toBeNull();
    }
  });
  it("拖动期间删除、插播或同步替换时拒绝提交", () => {
    expect(resolveSortableDrop(rows.slice(), rows.slice(1), 1, 8)).toBeNull();
    const changed = rows.slice();
    [changed[0], changed[1]] = [changed[1], changed[0]];
    expect(resolveSortableDrop(rows.slice(), changed, 1, 8)).toBeNull();
    expect(resolveSortableDrop(rows.slice(), rows.map(row => ({ ...row })), 1, 8)).toBeNull();
  });
});
