import type {
  Appeal20028Response,
  NotificationCategory,
  NotificationDetail,
  NotificationListQuery,
  NotificationListResult,
  NotificationSummary,
} from "../../src/types/notification";
import { currentAuthAttempt } from "../account/accountIdentity";
import {
  getAccountSession,
  refreshAccountSession,
  requestSystem,
  takeStartupNotificationSummary,
  unwrapResponse,
} from "./systemClient";

export class NotificationClientError extends Error {
  readonly code: number;
  readonly errorCode?: string;
  constructor(code: number, message: string, errorCode?: string) {
    super(message);
    this.name = "NotificationClientError";
    this.code = code;
    this.errorCode = errorCode;
  }
}

function scopedSession() {
  const owner = getAccountSession();
  const attempt = currentAuthAttempt();
  if (!owner.loggedIn) {
    throw new NotificationClientError(401, "请先登录账号");
  }
  return () => {
    const session = getAccountSession();
    if (
      session.loggedIn !== owner.loggedIn ||
      session.user.id !== owner.user.id ||
      attempt !== currentAuthAttempt()
    ) {
      throw new NotificationClientError(409, "账号状态已变更，请重新操作");
    }
    return session;
  };
}

async function scopedRequest<T>(
  path: string,
  options: { method?: "GET" | "POST"; body?: Record<string, unknown> } = {},
): Promise<T> {
  const current = scopedSession();
  const send = () => {
    const session = current();
    return requestSystem<T>(path, {
      method: options.method ?? "GET",
      token: session.token,
      body: options.body,
      recordFailure: false,
    });
  };
  let result = await send();
  current();
  if (result.code === 401) {
    if (current().loggedIn) {
      await refreshAccountSession({ forceNetwork: true });
    }
    current();
    result = await send();
    current();
  }
  if (!result.success || result.code !== 0) {
    const code = typeof result.code === "number" ? result.code : 500;
    const rawErrorCode = (result as { errorCode?: unknown }).errorCode;
    const errorCode = typeof rawErrorCode === "string" && rawErrorCode.trim() ? rawErrorCode.trim() : undefined;
    const msg =
      typeof result.msg === "string" && result.msg.trim()
        ? result.msg.trim()
        : code === 404
          ? "该通知不存在或已删除"
          : "通知请求失败，请稍后重试";
    throw new NotificationClientError(code, msg, errorCode);
  }
  return unwrapResponse(result);
}

export async function getNotificationSummary(fresh = false): Promise<NotificationSummary> {
  if (!fresh) {
    const cached = takeStartupNotificationSummary();
    if (cached) return cached;
  }
  if (!getAccountSession().loggedIn) {
    return { unreadCount: 0, latestAt: null };
  }
  return scopedRequest<NotificationSummary>("/api/notifications/summary");
}

export function listNotifications(query: NotificationListQuery = {}): Promise<NotificationListResult> {
  const offset = typeof query.offset === "number" && Number.isSafeInteger(query.offset) ? Math.max(0, query.offset) : 0;
  const limit = typeof query.limit === "number" && Number.isSafeInteger(query.limit) ? Math.max(1, Math.min(50, query.limit)) : 20;
  const params = new URLSearchParams({
    offset: String(offset),
    limit: String(limit),
  });
  if (query.category && query.category !== "all") {
    params.set("category", query.category);
  }
  if (query.unreadOnly) {
    params.set("unreadOnly", "1");
  }
  return scopedRequest<NotificationListResult>(`/api/notifications?${params.toString()}`);
}

export function getNotificationDetail(id: string, markRead = true): Promise<NotificationDetail> {
  const cleanId = id.trim();
  if (!cleanId) throw new NotificationClientError(400, "通知编号不能为空");
  return scopedRequest<NotificationDetail>(
    `/api/notifications/${encodeURIComponent(cleanId)}?markRead=${markRead ? "1" : "0"}`,
  );
}

export function markNotificationRead(id: string): Promise<{ id: string } & NotificationSummary> {
  const cleanId = id.trim();
  if (!cleanId) throw new NotificationClientError(400, "通知编号不能为空");
  return scopedRequest(`/api/notifications/${encodeURIComponent(cleanId)}/read`, {
    method: "POST",
    body: {},
  });
}

export function markAllNotificationsRead(
  category?: NotificationCategory | "all",
): Promise<{ markedCount: number } & NotificationSummary> {
  return scopedRequest("/api/notifications/read-all", {
    method: "POST",
    body: category && category !== "all" ? { category } : {},
  });
}

export async function appealCredential20028(
  credentialId: string,
  notificationId?: string,
): Promise<Appeal20028Response> {
  const cleanId = credentialId.trim();
  if (!cleanId) throw new NotificationClientError(400, "凭据编号不能为空");
  const cleanNotifId = typeof notificationId === "string" ? notificationId.trim() : "";
  try {
    return await scopedRequest<Appeal20028Response>(
      `/api/music-credentials/${encodeURIComponent(cleanId)}/appeal-20028`,
      { method: "POST", body: cleanNotifId ? { notificationId: cleanNotifId } : {} },
    );
  } catch (err) {
    if (err instanceof NotificationClientError && err.code !== 401) {
      return {
        passed: false,
        enabled: false,
        status: "unknown",
        message: err.message,
        checkedAt: Date.now(),
        errorCode: err.errorCode,
      };
    }
    throw err;
  }
}
