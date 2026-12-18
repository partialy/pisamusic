import { createPinia, setActivePinia } from "pinia";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { useQaStore } from "./qa";
import type { QaDetailItem, QaMyQuestionItem } from "@/types/qa";

const sampleDetail: QaDetailItem = {
  id: "qa-redeem",
  title: "兑换码怎么使用？",
  answer: "打开兑换码中心",
  isOfficial: true,
  askerName: "官方",
  content: { schemaVersion: 1, blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "打开兑换码中心" }] }] },
  commentCount: 1,
  permission: "commentable",
  status: "published",
  sortOrder: 1,
  askedAt: null,
  answeredAt: 1700000000000,
  updatedAt: 1700000000000,
};

const sampleMine: QaMyQuestionItem = {
  id: "my-1",
  title: "我的问题",
  description: "补充说明",
  status: "replied",
  privateReply: "私有回复",
  publicFaqId: "qa-redeem",
  publicAvailable: true,
  askedAt: 1700000000000,
  answeredAt: 1700000100000,
  updatedAt: 1700000100000,
};

describe("useQaStore", () => {
  beforeEach(() => {
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("restores tab scroll, keyword, and detail drawer scroll after action navigation", async () => {
    const api = {
      getQaPublicList: vi.fn(async () => ({
        list: [{ ...sampleDetail }],
        total: 1,
        offset: 0,
        limit: 20,
        hasMore: false,
      })),
      getQaItemDetail: vi.fn(async () => ({ ...sampleDetail })),
      getQaItemComments: vi.fn(async () => ({
        list: [],
        total: 0,
        offset: 0,
        limit: 20,
        hasMore: false,
      })),
    };
    vi.stubGlobal("window", { electronAPI: api, $message: { error: vi.fn(), warning: vi.fn(), success: vi.fn() } });

    const store = useQaStore();
    store.setActiveTab("faq");
    store.setKeyword("兑换码");
    store.saveTabScroll("faq", 240);
    await store.loadPublicList({ reset: true });
    await store.openDetail("qa-redeem");

    store.prepareReturnFromAction(380);
    const restored = store.consumePendingRestore();
    expect(restored).toEqual({ qaId: "qa-redeem", scrollTop: 380 });
    expect(store.keyword).toBe("兑换码");
    expect(store.tabScrolls.faq).toBe(240);
    expect(store.consumePendingRestore()).toBeNull();
  });

  it("reuses stable requestId on comment failure, preserves draft, and clears on success", async () => {
    let fail = true;
    const seenRequestIds: string[] = [];
    const api = {
      getQaItemDetail: vi.fn(async () => ({ ...sampleDetail })),
      getQaItemComments: vi.fn(async () => ({
        list: [],
        total: 0,
        offset: 0,
        limit: 20,
        hasMore: false,
      })),
      postQaComment: vi.fn(async (_id: string, input: { requestId: string; content: string }) => {
        seenRequestIds.push(input.requestId);
        if (fail) throw new Error("网络异常");
        return {
          kind: "comment" as const,
          comment: {
            id: "c-new",
            faqId: "qa-redeem",
            authorName: "Partial",
            isOfficial: false,
            content: input.content,
            hidden: false,
            createdAt: Date.now(),
            replyCount: 0,
            replies: [],
            hasMoreReplies: false,
          },
        };
      }),
    };
    vi.stubGlobal("window", { electronAPI: api, $message: { error: vi.fn(), warning: vi.fn(), success: vi.fn() } });

    const store = useQaStore();
    await store.openDetail("qa-redeem");
    store.setCommentDraft("这条评论失败后要保留");

    expect(await store.submitComment()).toBe(false);
    expect(store.commentDraft).toBe("这条评论失败后要保留");

    fail = false;
    expect(await store.submitComment()).toBe(true);
    expect(seenRequestIds).toHaveLength(2);
    expect(seenRequestIds[0]).toBe(seenRequestIds[1]);
    expect(store.commentDraft).toBe("");
    expect(store.comments[0].id).toBe("c-new");
    expect(store.detail?.commentCount).toBe(2);
  });

  it("clears personal state on account switch and drops stale in-flight my-questions responses", async () => {
    let resolvePending!: (value: unknown) => void;
    const api = {
      getMyQaQuestions: vi.fn(
        () =>
          new Promise((resolve) => {
            resolvePending = resolve;
          }),
      ),
    };
    vi.stubGlobal("window", { electronAPI: api, $message: { error: vi.fn(), warning: vi.fn(), success: vi.fn() } });

    const store = useQaStore();
    store.setAskDraft("未提交标题", "未提交说明");
    store.setCommentDraft("草稿");
    store.openMyQuestionsDrawer();
    expect(store.myDrawerOpen).toBe(true);

    store.handleAccountChanged(false);
    expect(store.myDrawerOpen).toBe(false);
    expect(store.askTitleDraft).toBe("");
    expect(store.commentDraft).toBe("");

    resolvePending({
      list: [sampleMine],
      total: 1,
      offset: 0,
      limit: 20,
      hasMore: false,
    });
    await Promise.resolve();
    await Promise.resolve();
    expect(store.myQuestions).toEqual([]);
    expect(store.hasRepliedMine).toBe(false);
  });

  it("marks 404 removed detail state cleanly without loading comments", async () => {
    const api = {
      getQaItemDetail: vi.fn(async () => {
        throw new Error("问题不存在或已撤下");
      }),
      getQaItemComments: vi.fn(),
    };
    vi.stubGlobal("window", { electronAPI: api, $message: { error: vi.fn(), warning: vi.fn(), success: vi.fn() } });

    const store = useQaStore();
    await store.openDetail("qa-gone");
    expect(store.detailNotFound).toBe(true);
    expect(store.detail).toBeNull();
    expect(api.getQaItemComments).not.toHaveBeenCalled();
  });
});
