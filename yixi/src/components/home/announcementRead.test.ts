import { describe, expect, it, vi } from "vitest";
import { createAnnouncementReadManager } from "./announcementRead";

describe("announcement read confirmation", () => {
  it("coalesces repeated confirmations and serializes persistence", async () => {
    let stored = ["old"];
    const send = vi.fn().mockResolvedValue(undefined);
    const persist = vi.fn(async (ids: string[]) => { stored = [...ids]; });
    const manager = createAnnouncementReadManager({ readStored: async () => stored, persist, send, report: vi.fn() });
    await manager.load();
    const a = { id: "a" };
    const first = manager.confirm(a);
    expect(manager.confirm(a)).toBe(first);
    expect(await Promise.all([first, manager.confirm({ id: "b" })])).toEqual([true, true]);
    expect(stored.sort()).toEqual(["a", "b", "old"]);
    expect(send).toHaveBeenCalledTimes(2);
    expect(manager.isRead(a)).toBe(true);
  });
  it("keeps failed rows unread; repeated notices only read for this session", async () => {
    let stored: string[] = [];
    const send = vi.fn().mockRejectedValueOnce(new Error("offline")).mockResolvedValue(undefined);
    const deps = { readStored: async () => stored, persist: async (ids: string[]) => { stored = [...ids]; }, send, report: vi.fn() };
    const manager = createAnnouncementReadManager(deps);
    const a = { id: "a" }, b = { id: "b", showEveryTime: true };
    expect(await manager.markAll([a, b])).toEqual({ marked: 1, failed: 1 });
    expect(manager.isRead(a)).toBe(false);
    expect(manager.isRead(b)).toBe(true);
    expect(stored).toEqual([]);
    expect(await manager.markAll([a, b])).toEqual({ marked: 1, failed: 0 });
    expect(stored).toEqual(["a"]);
    const restarted = createAnnouncementReadManager(deps);
    await restarted.load();
    expect(restarted.isRead(a)).toBe(true);
    expect(restarted.isRead(b)).toBe(false);
  });
  it("allows retry after persistence fails", async () => {
    const manager = createAnnouncementReadManager({
      readStored: async () => [], persist: vi.fn().mockRejectedValueOnce(new Error("db")).mockResolvedValue(undefined),
      send: vi.fn().mockResolvedValue(undefined), report: vi.fn(),
    });
    const notice = { id: "a" };
    expect(await manager.confirm(notice)).toBe(false);
    expect(manager.isRead(notice)).toBe(false);
    expect(await manager.confirm(notice)).toBe(true);
    expect(manager.isRead(notice)).toBe(true);
  });
});
