import { createPinia, setActivePinia } from "pinia";
import { describe, expect, it, vi } from "vitest";
import { useUserStore } from "./user";
import { useFeedbackUnreadStore } from "./feedbackUnread";
import { FeedbackReadState } from "./feedbackReadState";

type Item = Awaited<ReturnType<ElectronIpc["getFeedbackDetail"]>>;
const reply = (id: string, replyRead = false): Item => ({
  id, status: "replied", replyRead, repliedAt: "2026-12-10", replyContent: "回复",
} as Item);

describe("反馈逐条已读", () => {
  it("启动/列表不消费；仅确认 A，重复幂等；失败后重试、跨端先读及切账号隔离", async () => {
    setActivePinia(createPinia());
    const user = useUserStore();
    user.userInfo.id = "test-account";
    user.isLogin = true;
    const read = new Set<string>();
    let fail = false;
    let pause: Promise<void> | null = null;
    const api = {
      takeUnreadFeedbackReplies: vi.fn(async () => {
        const ids = ["A", "B"].filter(id => !read.has(id));
        return { total: ids.length, limit: 20, items: ids.map(id => ({ id })) };
      }),
      markFeedbackRepliesRead: vi.fn(async ({ ids }: { ids: string[] }) => {
        if (pause) await pause;
        if (fail) throw Error("offline");
        let marked = 0;
        for (const id of ids) if (!read.has(id)) { read.add(id); marked++; }
        return marked;
      }),
      getFeedbackDetail: vi.fn(async (id: string) => reply(id, read.has(id))),
    };
    vi.stubGlobal("window", { electronAPI: api });
    try {
      const store = useFeedbackUnreadStore();
      await store.sync(true);
      await store.sync(false, true);
      expect(store.total.value).toBe(2);
      expect(api.markFeedbackRepliesRead).not.toHaveBeenCalled();

      const first = store.markRead(reply("A"));
      const repeat = store.markRead(reply("A"));
      expect(first).toBe(repeat);
      expect(await first).toBe(true);
      expect(api.markFeedbackRepliesRead).toHaveBeenCalledExactlyOnceWith({ ids: ["A"] });
      expect(store.total.value).toBe(1);
      expect(store.applyConfirmed(reply("A")).replyRead).toBe(true);
      expect(store.applyConfirmed(reply("B")).replyRead).toBe(false);
      await store.sync(true, true); // 模拟下一次启动的真实服务端摘要
      expect(store.total.value).toBe(1);

      fail = true;
      expect(await store.markRead(reply("B"))).toBe(false);
      expect(store.total.value).toBe(1);
      expect(store.applyConfirmed(reply("B")).replyRead).toBe(false);
      fail = false;
      read.add("B"); // 另一端先读，marked=0 时查询详情核实。
      expect(await store.markRead(reply("B"))).toBe(true);
      expect(api.getFeedbackDetail).toHaveBeenCalledWith("B");
      await store.sync(true, true);
      expect(store.total.value).toBe(0);
      const calls = api.markFeedbackRepliesRead.mock.calls.length;
      expect(await store.markRead({ ...reply("C"), status: "pending" })).toBe(true);
      expect(api.markFeedbackRepliesRead).toHaveBeenCalledTimes(calls);

      let release!: () => void;
      pause = new Promise(resolve => { release = resolve; });
      const oldRequest = store.markRead(reply("C"));
      user.userInfo.id = "other-account";
      release();
      expect(await oldRequest).toBe(false);
      expect(store.total.value).toBe(0);
      expect(store.applyConfirmed(reply("C")).replyRead).toBe(false);
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it("过期快照不会覆盖新确认，已不在完整摘要的记录不会重复扣数", () => {
    const state = new FeedbackReadState();
    state.replace(state.revision, 2, ["A", "B"]);
    const stale = state.revision;
    state.confirm("A", "v1", true);
    state.confirm("A", "v1", true);
    expect(state.replace(stale, 2, ["A", "B"])).toBe(false);
    expect(state.total).toBe(1);
    state.replace(state.revision, 1, ["B"]);
    state.confirm("C", "v1", true);
    expect(state.total).toBe(1);
    expect(state.isConfirmed("A", "v2")).toBe(false);
  });
});
