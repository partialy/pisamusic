import { describe, expect, it } from "vitest";
import { businessDay, defaultSchedule, nextPlan } from "./policy";
const local = (h: number, m: number, d = 12) => new Date(2026, 11, d, h, m).getTime();
const fixed = { ...defaultSchedule, dailyEnabled: true };
const windowed = { ...fixed, mode: "window" as const };
describe("concept VIP schedule", () => {
  it("defaults to disabled", () => expect(nextPlan(defaultSchedule, local(7, 0))).toBeNull());
  it("keeps fixed local time", () => {
    expect(nextPlan(fixed, local(7, 0))?.atMillis).toBe(local(8, 0));
    expect(nextPlan(fixed, local(8, 0))?.atMillis).toBe(local(8, 0, 13));
  });
  it("preserves a window selection and chooses remaining time after a missed trigger", () => {
    const first = nextPlan(windowed, local(7, 0), undefined, () => 0.5)!;
    expect(first.atMillis).toBe(local(8, 30));
    expect(nextPlan(windowed, local(8, 0), first, () => 0)).toBe(first);
    expect(nextPlan(windowed, local(8, 40), first, () => 0)?.atMillis).toBe(local(8, 41));
  });
  it("rejects invalid windows", () => expect(() => nextPlan({...windowed, endMinute: 470}, local(7, 0))).toThrow());
  it("uses Shanghai business day", () => expect(businessDay(Date.parse("2026-12-12T16:00:00Z"))).toBe("2026-12-13"));
});
