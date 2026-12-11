import type {
  QaCommentItem,
  QaDetailItem,
  QaListQuery,
  QaMyQuestionItem,
  QaNormalizedPostCommentResult,
  QaPageQuery,
  QaPaginatedList,
  QaPostCommentInput,
  QaPublicListItem,
  QaReplyItem,
  QaSubmitQuestionInput,
} from "../../src/types/qa";
import {
  normalizeQaComment,
  normalizeQaPostCommentResult,
  normalizeQaReply,
} from "../../src/utils/qaContent";
import { currentAuthAttempt } from "../account/accountIdentity";
import {
  getAccountSession,
  refreshAccountSession,
  requestSystem,
  unwrapResponse,
} from "./systemClient";

export class QaClientError extends Error {
  readonly code: number;
  constructor(code: number, message: string) {
    super(message);
    this.name = "QaClientError";
    this.code = code;
  }
}

function scopedSession(requireLogin: boolean) {
  const owner = getAccountSession();
  const attempt = currentAuthAttempt();
  if (requireLogin && !owner.loggedIn) {
    throw new QaClientError(401, "请先登录账号");
  }
  return () => {
    const session = getAccountSession();
    if (
      session.loggedIn !== owner.loggedIn ||
      session.user.id !== owner.user.id ||
      attempt !== currentAuthAttempt()
    ) {
      throw new QaClientError(409, "账号状态已变更，请重新操作");
    }
    return session;
  };
}

function clampPagination(offset?: number, limit?: number, maxLimit = 50): { offset: number; limit: number } {
  const safeOffset = typeof offset === "number" && Number.isSafeInteger(offset) ? Math.max(0, offset) : 0;
  const safeLimit = typeof limit === "number" && Number.isSafeInteger(limit) ? Math.max(1, Math.min(maxLimit, limit)) : 20;
  return { offset: safeOffset, limit: safeLimit };
}

function encodeId(raw: string, label = "问题标识"): string {
  const value = typeof raw === "string" ? raw.trim() : "";
  if (!value) throw new QaClientError(400, `${label}不能为空`);
  return encodeURIComponent(value);
}

async function scopedRequest<T>(
  path: string,
  options: { login?: boolean; method?: "GET" | "POST"; body?: Record<string, unknown> } = {},
): Promise<T> {
  const requireLogin = options.login !== false;
  const current = scopedSession(requireLogin);
  const send = () => {
    const session = current();
    return requestSystem<T>(path, {
      method: options.method ?? "GET",
      token: session.loggedIn ? session.token : null,
      body: options.body,
      recordFailure: false,
    });
  };
  let result = await send();
  current();
  if (result.code === 401 && requireLogin) {
    if (current().loggedIn) {
      await refreshAccountSession({ forceNetwork: true });
    }
    current();
    result = await send();
    current();
  }
  if (!result.success || result.code !== 0) {
    const code = typeof result.code === "number" ? result.code : 500;
    const msg = typeof result.msg === "string" && result.msg.trim()
      ? result.msg.trim()
      : code === 404
        ? "该问答已撤下或不存在"
        : code === 403
          ? "当前问答暂不开放评论"
          : "请求失败，请稍后重试";
    throw new QaClientError(code, msg);
  }
  return unwrapResponse(result);
}

export function getQaPublicList(query: QaListQuery = {}): Promise<QaPaginatedList<QaPublicListItem>> {
  const { offset, limit } = clampPagination(query.offset, query.limit, 50);
  const params = new URLSearchParams();
  params.set("offset", String(offset));
  params.set("limit", String(limit));
  const keyword = typeof query.keyword === "string" ? query.keyword.trim().slice(0, 100) : "";
  if (keyword) params.set("keyword", keyword);
  return scopedRequest(`/api/client/qa/list?${params.toString()}`, { login: false });
}

export function getQaItemDetail(id: string): Promise<QaDetailItem> {
  return scopedRequest(`/api/client/qa/items/${encodeId(id)}`, { login: false });
}

export async function getQaItemComments(id: string, query: QaPageQuery = {}): Promise<QaPaginatedList<QaCommentItem>> {
  const { offset, limit } = clampPagination(query.offset, query.limit, 50);
  const page = await scopedRequest<QaPaginatedList<unknown>>(
    `/api/client/qa/items/${encodeId(id)}/comments?offset=${offset}&limit=${limit}`,
    { login: false },
  );
  return {
    ...page,
    list: Array.isArray(page?.list) ? page.list.map((item) => normalizeQaComment(item)) : [],
  };
}

export async function getQaCommentReplies(commentId: string, query: QaPageQuery = {}): Promise<QaPaginatedList<QaReplyItem>> {
  const { offset, limit } = clampPagination(query.offset, query.limit, 50);
  const page = await scopedRequest<QaPaginatedList<unknown>>(
    `/api/client/qa/comments/${encodeId(commentId, "评论标识")}/replies?offset=${offset}&limit=${limit}`,
    { login: false },
  );
  return {
    ...page,
    list: Array.isArray(page?.list) ? page.list.map((item) => normalizeQaReply(item)) : [],
  };
}

export function submitQaQuestion(input: QaSubmitQuestionInput): Promise<QaMyQuestionItem> {
  const requestId = typeof input?.requestId === "string" ? input.requestId.trim() : "";
  const title = typeof input?.title === "string" ? input.title.trim() : "";
  const description = typeof input?.description === "string" ? input.description.trim() : "";
  if (!requestId) throw new QaClientError(400, "缺少请求标识");
  if (!title) throw new QaClientError(400, "请填写问题标题");
  return scopedRequest("/api/client/qa/questions", {
    login: true,
    method: "POST",
    body: {
      requestId: requestId.slice(0, 64),
      title: title.slice(0, 200),
      description: description.slice(0, 2000),
    },
  });
}

export function getMyQaQuestions(query: QaPageQuery = {}): Promise<QaPaginatedList<QaMyQuestionItem>> {
  const { offset, limit } = clampPagination(query.offset, query.limit, 50);
  return scopedRequest(`/api/client/qa/my-questions?offset=${offset}&limit=${limit}`, { login: true });
}

export function getMyQaQuestionDetail(id: string): Promise<QaMyQuestionItem> {
  return scopedRequest(`/api/client/qa/my-questions/${encodeId(id, "提问标识")}`, { login: true });
}

export async function postQaComment(id: string, input: QaPostCommentInput): Promise<QaNormalizedPostCommentResult> {
  const requestId = typeof input?.requestId === "string" ? input.requestId.trim() : "";
  const content = typeof input?.content === "string" ? input.content.trim() : "";
  if (!requestId) throw new QaClientError(400, "缺少请求标识");
  if (!content) throw new QaClientError(400, "请输入评论内容");
  const body: Record<string, unknown> = {
    requestId: requestId.slice(0, 64),
    content: content.slice(0, 500),
  };
  if (typeof input.rootCommentId === "string" && input.rootCommentId.trim()) {
    body.rootCommentId = input.rootCommentId.trim();
  }
  if (typeof input.replyToCommentId === "string" && input.replyToCommentId.trim()) {
    body.replyToCommentId = input.replyToCommentId.trim();
  }
  const raw = await scopedRequest<unknown>(`/api/client/qa/items/${encodeId(id)}/comments`, {
    login: true,
    method: "POST",
    body,
  });
  return normalizeQaPostCommentResult(raw);
}
