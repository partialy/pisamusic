import type {
  ImAttachmentUploadResult,
  ImConversationDto,
  ImEnsureAuthorConversationResult,
  ImMarkReadResultDto,
  ImMessageDto,
  ImMessageModerationAction,
  ImMessageType,
  ImMessagesPageDto,
  ImModerateMessageResultDto,
  ImMuteInfo,
  ImPaginatedConversations,
  ImPeerProfile,
  ImSendMessageResultDto,
  ImUnreadSummaryDto,
  ImUserConfigDto,
  ImUserDetailDto,
} from "../../src/types/im";
import type { StorageUploadTicket } from "../../src/types/storageUpload";
import {
  getAccountSession,
  requestSystem,
  resolveSystemAssetUrl,
  unwrapResponse,
} from "../system/systemClient";

function requireImToken(): { token: string; userId: string } {
  const session = getAccountSession();
  if (!session.loggedIn || !session.token) {
    throw new Error("请先登录账号");
  }
  return { token: session.token, userId: session.user.id };
}

export function normalizeImPeerProfile<T extends ImPeerProfile | null | undefined>(profile: T): T {
  if (!profile) return profile;
  const avatarUrl = profile.avatarUrl ? resolveSystemAssetUrl(profile.avatarUrl) : "";
  return { ...profile, avatarUrl };
}

export function normalizeImMessage(msg: ImMessageDto): ImMessageDto {
  if (!msg?.payload?.url) return msg;
  return {
    ...msg,
    payload: {
      ...msg.payload,
      url: resolveSystemAssetUrl(msg.payload.url),
    },
  };
}

export function normalizeImConversation(conv: ImConversationDto): ImConversationDto {
  if (!conv) return conv;
  return {
    ...conv,
    peerProfile: normalizeImPeerProfile(conv.peerProfile),
  };
}

export function normalizeImConfig(cfg: ImUserConfigDto): ImUserConfigDto {
  if (!cfg) return cfg;
  return {
    ...cfg,
    author: normalizeImPeerProfile(cfg.author),
  };
}

export async function getImConfig(): Promise<ImUserConfigDto> {
  const { token } = requireImToken();
  const res = await requestSystem<ImUserConfigDto>("/api/im/config", {
    method: "GET",
    token,
    recordFailure: false,
  });
  return normalizeImConfig(unwrapResponse(res));
}

export async function ensureAuthorConversation(): Promise<ImEnsureAuthorConversationResult> {
  const { token } = requireImToken();
  const res = await requestSystem<ImEnsureAuthorConversationResult>("/api/im/conversations/author", {
    method: "POST",
    token,
    body: { type: "author" },
  });
  const data = unwrapResponse(res);
  return {
    ...data,
    conversation: normalizeImConversation(data.conversation),
  };
}

export async function listImConversations(params: {
  offset?: number;
  limit?: number;
  archived?: boolean;
  keyword?: string;
} = {}): Promise<ImPaginatedConversations> {
  const { token } = requireImToken();
  const qs = new URLSearchParams();
  qs.set("offset", String(Math.max(0, params.offset ?? 0)));
  qs.set("limit", String(Math.min(100, Math.max(1, params.limit ?? 50))));
  if (params.archived) qs.set("archived", "true");
  if (params.keyword?.trim()) qs.set("keyword", params.keyword.trim());
  const res = await requestSystem<ImPaginatedConversations>(`/api/im/conversations?${qs.toString()}`, {
    method: "GET",
    token,
  });
  const data = unwrapResponse(res);
  return {
    ...data,
    list: (data.list ?? []).map(normalizeImConversation),
  };
}

export async function listImMessages(params: {
  conversationId: string;
  offset?: number;
  limit?: number;
  snapshotSeq?: number;
  afterSeq?: number;
}): Promise<ImMessagesPageDto> {
  const { token } = requireImToken();
  const qs = new URLSearchParams();
  qs.set("offset", String(Math.max(0, params.offset ?? 0)));
  qs.set("limit", String(Math.min(100, Math.max(1, params.limit ?? 30))));
  if (typeof params.snapshotSeq === "number" && params.snapshotSeq > 0) {
    qs.set("snapshotSeq", String(params.snapshotSeq));
  }
  if (typeof params.afterSeq === "number" && params.afterSeq > 0) {
    qs.set("afterSeq", String(params.afterSeq));
  }
  const res = await requestSystem<ImMessagesPageDto>(
    `/api/im/conversations/${encodeURIComponent(params.conversationId)}/messages?${qs.toString()}`,
    {
      method: "GET",
      token,
    },
  );
  const data = unwrapResponse(res);
  return {
    ...data,
    list: (data.list ?? []).map(normalizeImMessage),
  };
}

export async function sendImMessageHttp(params: {
  conversationId: string;
  clientMessageId: string;
  content?: string;
  messageType?: ImMessageType;
  fileId?: string;
  isOriginal?: boolean;
}): Promise<ImSendMessageResultDto> {
  const { token } = requireImToken();
  const res = await requestSystem<ImSendMessageResultDto>(
    `/api/im/conversations/${encodeURIComponent(params.conversationId)}/messages`,
    {
      method: "POST",
      token,
      body: {
        clientMessageId: params.clientMessageId,
        content: params.content ?? "",
        messageType: params.messageType ?? "text",
        ...(params.fileId ? { fileId: params.fileId } : {}),
        ...(typeof params.isOriginal === "boolean" ? { isOriginal: params.isOriginal } : {}),
      },
    },
  );
  const data = unwrapResponse(res);
  return {
    ...data,
    message: normalizeImMessage(data.message),
  };
}

export async function moderateImMessage(params: {
  conversationId: string;
  messageId: string;
  action: ImMessageModerationAction;
}): Promise<ImModerateMessageResultDto> {
  const { token } = requireImToken();
  const res = await requestSystem<ImModerateMessageResultDto>(
    `/api/im/conversations/${encodeURIComponent(params.conversationId)}/messages/${encodeURIComponent(params.messageId)}/moderation`,
    {
      method: "POST",
      token,
      body: { action: params.action },
    },
  );
  return unwrapResponse(res);
}

export async function markImConversationReadHttp(
  conversationId: string,
  throughSeq: number,
): Promise<ImMarkReadResultDto> {
  const { token } = requireImToken();
  const res = await requestSystem<ImMarkReadResultDto>(
    `/api/im/conversations/${encodeURIComponent(conversationId)}/read`,
    {
      method: "POST",
      token,
      body: { throughSeq },
      recordFailure: false,
    },
  );
  return unwrapResponse(res);
}

export async function getImUnreadSummary(): Promise<ImUnreadSummaryDto> {
  const { token } = requireImToken();
  const res = await requestSystem<ImUnreadSummaryDto>("/api/im/unread", {
    method: "GET",
    token,
    recordFailure: false,
  });
  return unwrapResponse(res);
}

export async function muteImUser(params: {
  userId: string;
  mutedUntil?: number | null;
  reason?: string;
}): Promise<ImMuteInfo & { userId: string }> {
  const { token } = requireImToken();
  const res = await requestSystem<ImMuteInfo & { userId: string }>(
    `/api/im/mutes/${encodeURIComponent(params.userId)}`,
    {
      method: "PUT",
      token,
      body: {
        mutedUntil: params.mutedUntil ?? null,
        reason: params.reason ?? "",
      },
    },
  );
  return unwrapResponse(res);
}

export async function unmuteImUser(userId: string): Promise<{ userId: string; removed: boolean }> {
  const { token } = requireImToken();
  const res = await requestSystem<{ userId: string; removed: boolean }>(
    `/api/im/mutes/${encodeURIComponent(userId)}`,
    {
      method: "DELETE",
      token,
    },
  );
  return unwrapResponse(res);
}

export async function getImUserDetail(userId: string): Promise<ImUserDetailDto> {
  const { token } = requireImToken();
  const res = await requestSystem<ImUserDetailDto>(
    `/api/im/users/${encodeURIComponent(userId)}/detail`,
    {
      method: "GET",
      token,
    },
  );
  const data = unwrapResponse(res);
  return {
    ...data,
    avatarUrl: data.avatarUrl ? resolveSystemAssetUrl(data.avatarUrl) : "",
  };
}

export async function createImAttachmentToken(params: {
  conversationId: string;
  kind: "image" | "file";
  fileName: string;
  fileSize: number;
  mimeType: string;
}): Promise<StorageUploadTicket> {
  const { token } = requireImToken();
  const res = await requestSystem<StorageUploadTicket>(
    `/api/im/conversations/${encodeURIComponent(params.conversationId)}/attachments/token`,
    {
      method: "POST",
      token,
      body: {
        kind: params.kind,
        fileName: params.fileName,
        fileSize: params.fileSize,
        mimeType: params.mimeType,
      },
    },
  );
  return unwrapResponse(res);
}

export async function requestImUploadParts(
  sessionId: string,
  partNumbers: number[],
): Promise<Array<{ partNumber: number; uploadUrl: string }>> {
  const { token } = requireImToken();
  const res = await requestSystem<Array<{ partNumber: number; uploadUrl: string }>>(
    `/api/im/uploads/${encodeURIComponent(sessionId)}/parts`,
    {
      method: "POST",
      token,
      body: { partNumbers },
    },
  );
  return unwrapResponse(res);
}

export async function abortImUpload(sessionId: string): Promise<void> {
  try {
    const { token } = requireImToken();
    await requestSystem(`/api/im/uploads/${encodeURIComponent(sessionId)}/abort`, {
      method: "POST",
      token,
      body: {},
      recordFailure: false,
    });
  } catch {
    // best-effort cleanup
  }
}

export async function completeImAttachmentUpload(params: {
  conversationId: string;
  kind: "image" | "file";
  sessionId: string;
  fileName: string;
  width?: number;
  height?: number;
  isOriginal?: boolean;
}): Promise<ImAttachmentUploadResult> {
  const { token } = requireImToken();
  const res = await requestSystem<ImAttachmentUploadResult>(
    `/api/im/conversations/${encodeURIComponent(params.conversationId)}/attachments/complete`,
    {
      method: "POST",
      token,
      body: {
        kind: params.kind,
        sessionId: params.sessionId,
        fileName: params.fileName,
        ...(typeof params.width === "number" && params.width > 0 ? { width: params.width } : {}),
        ...(typeof params.height === "number" && params.height > 0 ? { height: params.height } : {}),
        ...(typeof params.isOriginal === "boolean" ? { isOriginal: params.isOriginal } : {}),
      },
    },
  );
  const data = unwrapResponse(res);
  return {
    ...data,
    url: data.url ? resolveSystemAssetUrl(data.url) : "",
  };
}
