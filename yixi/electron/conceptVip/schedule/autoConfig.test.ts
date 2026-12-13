import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { computeNextPick, createAutoConfigStore, defaultAutoSettings, validateAutoSettings } from "./autoConfig";

function localEpoch(day: number, hour: number, minute: number): number {
  return new Date(2026, 11, day, hour, minute, 0, 0).getTime();
}

describe("desktop auto checkin window schedule & config", () => {
  it("picks within today window when allowToday=true before window", () => {
    const picked = computeNextPick("window", 9 * 60, 10 * 60, true, localEpoch(12, 8, 30), () => 0.5);
    expect(picked).toBeGreaterThanOrEqual(localEpoch(12, 9, 0));
    expect(picked).toBeLessThan(localEpoch(12, 10, 0));
  });

  it("picks remaining today window when allowToday=true inside window", () => {
    const picked = computeNextPick("window", 9 * 60, 10 * 60, true, localEpoch(12, 9, 50), () => 0.5);
    expect(picked).toBeGreaterThanOrEqual(localEpoch(12, 9, 51));
    expect(picked).toBeLessThan(localEpoch(12, 10, 0));
  });

  it("rolls to tomorrow when allowToday=false inside today window", () => {
    const picked = computeNextPick("window", 9 * 60, 10 * 60, false, localEpoch(12, 9, 10), () => 0.25);
    expect(picked).toBeGreaterThanOrEqual(localEpoch(13, 9, 0));
    expect(picked).toBeLessThan(localEpoch(13, 10, 0));
  });

  it("supports fixed mode exact minute", () => {
    expect(computeNextPick("fixed", 8 * 60 + 30, 9 * 60, true, localEpoch(12, 8, 0))).toBe(localEpoch(12, 8, 30));
    expect(computeNextPick("fixed", 8 * 60 + 30, 9 * 60, true, localEpoch(12, 8, 30))).toBe(localEpoch(13, 8, 30));
  });

  it("validates settings boundaries and persists atomically", () => {
    expect(() => validateAutoSettings({ ...defaultAutoSettings(), autoEnabled: true, accounts: [] })).toThrow();
    expect(() => validateAutoSettings({ ...defaultAutoSettings(), mode: "window", startMinute: 600, endMinute: 600 })).toThrow();
    expect(() => validateAutoSettings({ ...defaultAutoSettings(), accounts: ["123", "123"] })).toThrow();

    const dir = mkdtempSync(join(tmpdir(), "concept-vip-auto-"));
    try {
      const store = createAutoConfigStore(dir);
      const saved = store.save({
        ...defaultAutoSettings(),
        autoEnabled: true,
        openToCheckin: true,
        autoRefreshWeekly: true,
        accounts: ["12345"],
      });
      expect(saved.autoEnabled).toBe(true);
      expect(saved.autoRefreshWeekly).toBe(true);
      store.updateNextPick(localEpoch(12, 9, 15));
      expect(store.read().nextPickEpochMillis).toBe(localEpoch(12, 9, 15));
      const afterRemove = store.removeAccount("12345");
      expect(afterRemove.autoEnabled).toBe(false);
      expect(afterRemove.openToCheckin).toBe(false);
      expect(afterRemove.autoRefreshWeekly).toBe(false);
      expect(afterRemove.nextPickEpochMillis).toBe(0);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
