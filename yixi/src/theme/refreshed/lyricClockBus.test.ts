import { describe, expect, it, vi } from "vitest";
import { LyricClockBus } from "@/lyricStyles/lyricClockBus";

describe("LyricClockBus", () => {
  it("pushes timestamps directly to active subscribers and cleans up on unsubscribe", () => {
    const bus = new LyricClockBus(1200);
    expect(bus.getTimeMs()).toBe(1200);
    expect(bus.subscriberCount).toBe(0);

    const fn1 = vi.fn();
    const fn2 = vi.fn();
    const unsub1 = bus.subscribe(fn1);
    const unsub2 = bus.subscribe(fn2);
    expect(bus.subscriberCount).toBe(2);

    bus.emit(2450);
    expect(bus.getTimeMs()).toBe(2450);
    expect(fn1).toHaveBeenCalledWith(2450);
    expect(fn2).toHaveBeenCalledWith(2450);

    unsub1();
    bus.emit(3100);
    expect(fn1).toHaveBeenCalledTimes(1);
    expect(fn2).toHaveBeenLastCalledWith(3100);

    unsub2();
    expect(bus.subscriberCount).toBe(0);
  });
});
