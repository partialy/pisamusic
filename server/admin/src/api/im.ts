import {
  fetchWithAuth,
  parseJson,
  uploadStorageFile,
  type UploadProgressHandler,
  type UploadTokenResponse,
} from "./client";
import type { PaginatedListData } from "../types/config";
import {
  ImApiError,
  type AdminImConfig,
  type AdminImConversationPage,
  type AdminImMuteItem,
  type ImAdminInboxFilter,
  type ImLastMessageSummary,
  type ImMessage,
  type ImMessageModerationAction,
  type ImMessageType,
  type ImMessageVisibility,
  type ImMessagesPage,
  type ImMuteInfo,
  type ImUnreadSummary,
  type ImUserDetail,
  type UpdateAdminImConfigPayload,
} from "../types/im";

async function imRequest<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetchWithAuth(`/api/admin/im${path}`, init);
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || body.data == null) {
    const rawData = body.data as Record<string, unknown> | null;
    const errorCode = typeof rawData?.errorCode === "string" ? rawData.errorCode : undefined;
    throw new ImApiError(body.msg || `请求失败（HTTP ${res.status}）`, res.status, errorCode, rawData ?? undefined);
  }
  return body.data;
}

export function fetchAdminImConfig(signal?: AbortSignal): Promise<AdminImConfig> {
  return imRequest<AdminImConfig>("/config", { signal });
}

export function saveAdminImConfig(payload: UpdateAdminImConfigPayload): Promise<AdminImConfig> {
  return imRequest<AdminImConfig>("/config", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

export async function uploadImOfficialAvatar(
  file: File,
  onProgress?: UploadProgressHandler,
): Promise<{ fileId: string; avatarUrl: string }> {
  const token = await imRequest<UploadTokenResponse>("/config/official-avatar/token", {
    method: "POST",
    body: JSON.stringify({
      fileName: file.name,
      fileSize: file.size,
      mimeType: file.type,
    }),
  });
  await uploadStorageFile(file, token, onProgress);
  return imRequest<{ fileId: string; avatarUrl: string }>("/config/official-avatar/complete", {
    method: "POST",
    body: JSON.stringify({ sessionId: token.sessionId }),
  });
}

export interface UploadedImAttachment {
  fileId: string;
  kind: "image" | "file";
  url: string;
  fileName: string;
  ext: string;
  mimeType: string;
  fileSize: number;
  width?: number;
  height?: number;
  isOriginal?: boolean;
}

export async function uploadAdminImAttachment(
  conversationId: string,
  file: File,
  options: {
    kind: "image" | "file";
    width?: number;
    height?: number;
    isOriginal?: boolean;
    onProgress?: UploadProgressHandler;
  },
): Promise<UploadedImAttachment> {
  const encodedConvId = encodeURIComponent(conversationId);
  const token = await imRequest<UploadTokenResponse>(`/conversations/${encodedConvId}/attachments/token`, {
    method: "POST",
    body: JSON.stringify({
      kind: options.kind,
      fileName: file.name,
      fileSize: file.size,
      mimeType: file.type,
    }),
  });
  await uploadStorageFile(file, token, options.onProgress);
  return imRequest<UploadedImAttachment>(`/conversations/${encodedConvId}/attachments/complete`, {
    method: "POST",
    body: JSON.stringify({
      kind: options.kind,
      sessionId: token.sessionId,
      fileName: file.name,
      ...(options.width ? { width: options.width } : {}),
      ...(options.height ? { height: options.height } : {}),
      ...(options.isOriginal !== undefined ? { isOriginal: options.isOriginal } : {}),
    }),
  });
}

export function fetchAdminImConversations(
  params: {
    offset?: number;
    limit?: number;
    keyword?: string;
    filter?: ImAdminInboxFilter;
  },
  signal?: AbortSignal,
): Promise<AdminImConversationPage> {
  const query = new URLSearchParams();
  if (params.offset !== undefined) query.set("offset", String(params.offset));
  if (params.limit !== undefined) query.set("limit", String(params.limit));
  if (params.keyword?.trim()) query.set("keyword", params.keyword.trim());
  if (params.filter && params.filter !== "all") query.set("filter", params.filter);
  const qs = query.toString();
  return imRequest<AdminImConversationPage>(`/conversations${qs ? `?${qs}` : ""}`, { signal });
}

export function fetchAdminImMessages(
  conversationId: string,
  params: {
    offset?: number;
    limit?: number;
    snapshotSeq?: number;
    afterSeq?: number;
  } = {},
  signal?: AbortSignal,
): Promise<ImMessagesPage> {
  const query = new URLSearchParams();
  if (params.offset !== undefined) query.set("offset", String(params.offset));
  if (params.limit !== undefined) query.set("limit", String(params.limit));
  if (params.snapshotSeq !== undefined) query.set("snapshotSeq", String(params.snapshotSeq));
  if (params.afterSeq !== undefined) query.set("afterSeq", String(params.afterSeq));
  const qs = query.toString();
  return imRequest<ImMessagesPage>(
    `/conversations/${encodeURIComponent(conversationId)}/messages${qs ? `?${qs}` : ""}`,
    { signal },
  );
}

export function sendAdminImMessage(
  conversationId: string,
  payload: {
    clientMessageId: string;
    messageType?: ImMessageType;
    content?: string;
    fileId?: string;
    isOriginal?: boolean;
  },
): Promise<{ message: ImMessage; deduplicated: boolean }> {
  return imRequest<{ message: ImMessage; deduplicated: boolean }>(
    `/conversations/${encodeURIComponent(conversationId)}/messages`,
    {
      method: "POST",
      body: JSON.stringify(payload),
    },
  );
}

export function moderateAdminImMessage(
  conversationId: string,
  messageId: string,
  action: ImMessageModerationAction,
): Promise<{
  conversationId: string;
  messageId: string;
  seq: number;
  action: ImMessageModerationAction;
  visibility: ImMessageVisibility;
  lastMessage: ImLastMessageSummary | null;
  changed: boolean;
}> {
  return imRequest(
    `/conversations/${encodeURIComponent(conversationId)}/messages/${encodeURIComponent(messageId)}/moderation`,
    {
      method: "POST",
      body: JSON.stringify({ action }),
    },
  );
}

export function markAdminImConversationRead(
  conversationId: string,
  throughSeq: number,
): Promise<{
  conversationId: string;
  readSeq: number;
  unreadCount: number;
  version: number;
  totalUnread: ImUnreadSummary;
}> {
  return imRequest(`/conversations/${encodeURIComponent(conversationId)}/read`, {
    method: "POST",
    body: JSON.stringify({ throughSeq }),
  });
}

export function fetchAdminImMutes(
  params: { keyword?: string; activeOnly?: boolean; offset?: number; limit?: number } = {},
  signal?: AbortSignal,
): Promise<PaginatedListData<AdminImMuteItem>> {
  const query = new URLSearchParams();
  if (params.keyword?.trim()) query.set("keyword", params.keyword.trim());
  if (params.activeOnly !== undefined) query.set("activeOnly", String(params.activeOnly));
  if (params.offset !== undefined) query.set("offset", String(params.offset));
  if (params.limit !== undefined) query.set("limit", String(params.limit));
  const qs = query.toString();
  return imRequest<PaginatedListData<AdminImMuteItem>>(`/mutes${qs ? `?${qs}` : ""}`, { signal });
}

export function fetchAdminImUserMute(userId: string): Promise<ImMuteInfo & { userId: string }> {
  return imRequest<ImMuteInfo & { userId: string }>(`/mutes/${encodeURIComponent(userId)}`);
}

export function saveAdminImUserMute(
  userId: string,
  payload: { mutedUntil: number | null; reason: string },
): Promise<ImMuteInfo & { userId: string }> {
  return imRequest<ImMuteInfo & { userId: string }>(`/mutes/${encodeURIComponent(userId)}`, {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

export function deleteAdminImUserMute(userId: string): Promise<{ userId: string; removed: boolean }> {
  return imRequest<{ userId: string; removed: boolean }>(`/mutes/${encodeURIComponent(userId)}`, {
    method: "DELETE",
  });
}

export function fetchAdminImUserDetail(userId: string, signal?: AbortSignal): Promise<ImUserDetail> {
  return imRequest<ImUserDetail>(`/users/${encodeURIComponent(userId)}/detail`, { signal });
}
