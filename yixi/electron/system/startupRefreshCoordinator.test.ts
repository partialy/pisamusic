import { describe, expect, it, vi } from "vitest";
import { createStartupRefreshCoordinator } from "./startupRefreshCoordinator";

describe("startup reconnect", () => {
  it("shares a retry and leaves playback untouched on failure and success", async () => {
    const run = createStartupRefreshCoordinator();
    const playback = { track: "local.mp3", position: 36, queue: ["local.mp3", "next.mp3"], paused: false };
    const before = structuredClone(playback);
    const discover = vi.fn().mockResolvedValue(undefined);
    const startup = vi.fn().mockRejectedValueOnce(new Error("offline")).mockResolvedValue(undefined);
    const onBlocked = vi.fn();
    const options = { localMode: true, reconnect: true, discover, startup, isBlocked: () => false, onBlocked };
    expect(await run({ ...options, reconnect: false })).toEqual({ refreshed: false, skipped: true });
    const a = run(options);
    expect(run(options)).toBe(a);
    expect(await a).toMatchObject({ refreshed: false, reason: "offline" });
    expect(discover).toHaveBeenCalledTimes(1);
    expect(playback).toEqual(before);
    expect(await run(options)).toMatchObject({ refreshed: true });
    expect(startup).toHaveBeenCalledTimes(2);
    expect(startup).toHaveBeenLastCalledWith(true);
    expect(playback).toEqual(before);
    expect(onBlocked).not.toHaveBeenCalled();
  });
  it("does not dismiss the local player on a blocked reconnect", async () => {
    const run = createStartupRefreshCoordinator();
    const onBlocked = vi.fn();
    const options = { reconnect: true, discover: vi.fn(), startup: vi.fn().mockRejectedValue(new Error("locked")), isBlocked: () => true, onBlocked };
    expect(await run({ ...options, localMode: true })).toMatchObject({ refreshed: false, blocked: true });
    expect(onBlocked).not.toHaveBeenCalled();
    await run({ ...options, localMode: false });
    expect(onBlocked).toHaveBeenCalledWith("locked");
  });
});
