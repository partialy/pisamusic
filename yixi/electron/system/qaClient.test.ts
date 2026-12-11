import { beforeEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => ({
  session: { loggedIn: true, token: "jwt-a", user: { id: "user-a" } },
  attempt: 1,
  request: vi.fn(),
  refresh: vi.fn(),
}));

vi.mock("../account/accountIdentity", () => ({
  currentAuthAttempt: () => mocks.attempt,
}));

vi.mock("./systemClient", () => ({
  getAccountSession: () => mocks.session,
  refreshAccountSession: mocks.refresh,
  requestSystem: mocks.request,
  unwrapResponse: (r: { success: boolean; data: unknown }) => {
    if (!r.success) throw new Error("failed");
    return r.data;
  },
}));

import {
  getMyQaQuestions,
  getQaCommentReplies,
  getQaItemComments,
  getQaItemDetail,
  getQaPublicList,
  postQaComment,
  QaClientError,
  submitQaQuestion,
} from "./qaClient";

const ok = (data: unknown) => ({ code: 0, success: true, data });

beforeEach(() => {
  mocks.session = { loggedIn: true, token: "jwt-a", user: { id: "user-a" } };
  mocks.attempt = 1;
  mocks.request.mockReset();
  mocks.refresh.mockReset();
});

describe("qaClient", () => {
  it("allows guest access to public list/detail and clamps pagination", async () => {
    mocks.session = { loggedIn: false, token: "", user: { id: "" } };
    mocks.request
      .mockResolvedValueOnce(ok({ list: [], total: 0, offset: 0, limit: 50, hasMore: false }))
      .mockResolvedValueOnce(ok({ id: "qa-1", title: "Q", content: [] }));

    await getQaPublicList({ offset: -5, limit: 99, keyword: "  兑换码  " });
    await getQaItemDetail("qa-1");

    expect(mocks.request).toHaveBeenNthCalledWith(
      1,
      "/api/client/qa/list?offset=0&limit=50&keyword=%E5%85%91%E6%8D%A2%E7%A0%81",
      expect.objectContaining({ method: "GET", token: null }),
    );
    expect(mocks.request).toHaveBeenNthCalledWith(
      2,
      "/api/client/qa/items/qa-1",
      expect.objectContaining({ method: "GET", token: null }),
    );
  });

  it("blocks guest write and my-questions requests without network call", async () => {
    mocks.session = { loggedIn: false, token: "", user: { id: "" } };
    await expect(getMyQaQuestions()).rejects.toThrow("请先登录");
    await expect(submitQaQuestion({ requestId: "req-1", title: "测试" })).rejects.toThrow("请先登录");
    await expect(postQaComment("qa-1", { requestId: "req-2", content: "评论" })).rejects.toThrow("请先登录");
    expect(mocks.request).not.toHaveBeenCalled();
  });

  it("refreshes token on 401 for login-required endpoints and aborts on account switch", async () => {
    mocks.request
      .mockResolvedValueOnce({ code: 401, success: false, msg: "expired" })
      .mockResolvedValueOnce(ok({ id: "q-1", title: "标题", status: "pending" }));
    mocks.refresh.mockImplementation(async () => {
      mocks.session.token = "jwt-refreshed";
    });

    const created = await submitQaQuestion({ requestId: "req-1", title: "标题", description: "说明" });
    expect(created.id).toBe("q-1");
    expect(mocks.request).toHaveBeenCalledTimes(2);
    expect(mocks.request.mock.calls[1][1]).toMatchObject({ token: "jwt-refreshed" });

    mocks.request.mockReset();
    mocks.refresh.mockReset();
    mocks.request.mockResolvedValueOnce({ code: 401, success: false });
    mocks.refresh.mockImplementation(async () => {
      mocks.session = { loggedIn: true, token: "jwt-b", user: { id: "user-b" } };
      mocks.attempt += 1;
    });

    await expect(getMyQaQuestions()).rejects.toMatchObject({ code: 409 });
    expect(mocks.request).toHaveBeenCalledTimes(1);
  });

  it("normalizes authorNickname/replyToNickname and flat comment responses", async () => {
    mocks.request
      .mockResolvedValueOnce(
        ok({
          list: [
            {
              id: "c1",
              faqId: "qa-1",
              authorNickname: "海风",
              isOfficial: false,
              content: "很有用",
              hidden: false,
              createdAt: 1000,
              replyCount: 2,
              replies: [
                {
                  id: "r1",
                  rootCommentId: "c1",
                  replyToCommentId: "c1",
                  replyToNickname: "海风",
                  authorNickname: "官方",
                  isOfficial: true,
                  content: "谢谢支持",
                  hidden: false,
                  createdAt: 2000,
                },
              ],
              hasMoreReplies: true,
            },
          ],
          total: 1,
          offset: 0,
          limit: 20,
          hasMore: false,
        }),
      )
      .mockResolvedValueOnce(
        ok({
          list: [
            {
              id: "r2",
              rootCommentId: "c1",
              replyToCommentId: "r1",
              replyToNickname: "官方",
              authorNickname: "Partial",
              isOfficial: false,
              content: "收到",
              hidden: false,
              createdAt: 3000,
            },
          ],
          total: 2,
          offset: 1,
          limit: 20,
          hasMore: false,
        }),
      )
      .mockResolvedValueOnce(
        ok({
          id: "r3",
          faqId: "qa-1",
          rootCommentId: "c1",
          replyToCommentId: "r2",
          replyToNickname: "Partial",
          authorNickname: "林小北",
          isOfficial: false,
          content: "加一",
          hidden: false,
          createdAt: 4000,
        }),
      );

    const comments = await getQaItemComments("qa-1");
    expect(comments.list[0].authorName).toBe("海风");
    expect(comments.list[0].replies[0].authorName).toBe("官方");
    expect(comments.list[0].replies[0].replyToName).toBe("海风");

    const replies = await getQaCommentReplies("c1", { offset: 1, limit: 20 });
    expect(replies.list[0].authorName).toBe("Partial");
    expect(replies.list[0].replyToName).toBe("官方");

    const posted = await postQaComment("qa-1", {
      requestId: "cmt-1",
      content: "加一",
      rootCommentId: "c1",
      replyToCommentId: "r2",
    });
    expect(posted.kind).toBe("reply");
    if (posted.kind === "reply") {
      expect(posted.reply.authorName).toBe("林小北");
      expect(posted.reply.replyToName).toBe("Partial");
    }
  });

  it("propagates 404 as QaClientError with removed message", async () => {
    mocks.request.mockResolvedValueOnce({ code: 404, success: false, msg: "问题不存在或已撤下" });
    await expect(getQaItemDetail("gone")).rejects.toBeInstanceOf(QaClientError);
    mocks.request.mockResolvedValueOnce({ code: 404, success: false, msg: "" });
    await expect(getQaItemDetail("gone")).rejects.toMatchObject({ code: 404, message: "该问答已撤下或不存在" });
  });
});
