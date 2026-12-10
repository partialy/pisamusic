import { describe, expect, it } from "vitest";
import { partitionBytes, storagePercentages, validBytes, formatStorageBytes } from "./storageMath";
describe("分项存储", () => {
  it("限制子项，不重复累计", () => {
    expect(partitionBytes(100, 40)).toEqual({ rest: 60, part: 40 });
    expect(partitionBytes(100, 200)).toEqual({ rest: 0, part: 100 });
    expect(partitionBytes(100, -2)).toEqual({ rest: 100, part: 0 });
  });
  it("非法数据及零容量", () => {
    expect(validBytes(Infinity)).toBe(0);
    expect(validBytes(-1)).toBe(0);
    expect(storagePercentages([0, NaN, -1])).toEqual({ total: 0, percentages: [0, 0, 0] });
    expect(storagePercentages([25, 75])).toEqual({ total: 100, percentages: [25, 75] });
    expect(formatStorageBytes(1024)).toBe("1.0 KiB");
  });
});
