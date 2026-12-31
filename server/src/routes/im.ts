import { Router, type NextFunction, type Request, type Response } from "express";
import { getUserAuth, requireUserJwt, type UserAuthedRequest } from "../middleware/requireUserJwt";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { createStorageUploadsRouter } from "./storageUploads";
import { getUserImConfig, readImSettings } from "../services/im/imConfigService";
import { resolveImRole } from "../services/im/imAccessService";
import {
  completeImAttachmentUpload,
  createImAttachmentUploadToken,
} from "../services/im/imAttachmentService";
import {
  ensureAuthorConversationForUser,
  listUserConversations,
} from "../services/im/imConversationService";
import {
  listConversationMessages,
  moderateImMessage,
  sendImMessage,
} from "../services/im/imMessageService";
import {
  getAdminUserMute,
  removeAdminUserMute,
  setAdminUserMute,
} from "../services/im/imMuteService";
import { getImUserDetail } from "../services/im/imProfileService";
import {
  getUserUnreadSummary,
  markConversationRead,
} from "../services/im/imUnreadService";
import {
  publishImMessage,
  publishImMessageModeration,
  publishImMuteUpdated,
  publishImRead,
} from "../realtime/im/imPublisher";
import { ImError } from "../services/im/imTypes";
import { fail, ok } from "../types/response";

export const imRouter = Router();

function noStore(_req: Request, res: Response, next: NextFunction): void {
  res.setHeader("Cache-Control", "no-store");
  next();
}

const FORBIDDEN_CLIENT_FIELDS = [
  "senderUserId",
  "recipientUserId",
  "role",
  "isOfficial",
  "isPinned",
  "peerProfile",
  "adminOperatorId",
  "adminOperatorUsername",
] as const;

function assertNoForgedFields(body: unknown): void {
  if (!body || typeof body !== "object") return;
  const record = body as Record<string, unknown>;
  for (const field of FORBIDDEN_CLIENT_FIELDS) {
    if (record[field] !== undefined) {
      throw new ImError("IM_FORBIDDEN", `不允许客户端提交受保护字段 ${field}`, 403);
    }
  }
}

export function handleImRouteError(res: Response, error: unknown, fallback: string): void {
  if (error instanceof ImError) {
    res.status(error.httpStatus).json({
      msg: error.message,
      code: error.httpStatus,
      data: { errorCode: error.code, ...(error.details ?? {}) },
      success: false,
    });
    return;
  }
  const message = error instanceof Error && error.message ? error.message : fallback;
  res.status(500).json(fail(message, 500));
}

imRouter.use(noStore);
imRouter.use(requireUserJwt);
imRouter.use(
  requireModulePermission("contact_author", {
    exemptUser: async (userId) => {
      const settings = await readImSettings();
      return resolveImRole(userId, settings) === "author";
    },
  }),
);
imRouter.use("/uploads", createStorageUploadsRouter((req) => `user:${getUserAuth(req as UserAuthedRequest).userId}`));

imRouter.get("/config", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    return res.json(ok(await getUserImConfig(userId)));
  } catch (error) {
    handleImRouteError(res, error, "读取即时通讯配置失败");
    return undefined;
  }
});

imRouter.post("/conversations/author", async (req: UserAuthedRequest, res) => {
  try {
    assertNoForgedFields(req.body);
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { userId } = getUserAuth(req);
    const result = await ensureAuthorConversationForUser(userId, { type: body.type });
    return res.json(ok(result));
  } catch (error) {
    handleImRouteError(res, error, "创建联系作者会话失败");
    return undefined;
  }
});

// 显式拒绝除 /conversations/author 外的任意会话创建（如伪造 direct_friend / 任意 userId）
imRouter.post("/conversations", (_req, res) => {
  handleImRouteError(res, new ImError("IM_FORBIDDEN", "当前版本仅支持联系作者会话", 403), "禁止创建会话");
});

imRouter.get("/conversations", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const data = await listUserConversations(userId, {
      offset: req.query.offset,
      limit: req.query.limit,
      archived: req.query.archived,
      keyword: req.query.keyword,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "获取会话列表失败");
    return undefined;
  }
});

imRouter.get("/conversations/:id/messages", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const data = await listConversationMessages({
      actorUserId: userId,
      conversationId: String(req.params.id ?? ""),
      offset: req.query.offset,
      limit: req.query.limit,
      snapshotSeq: req.query.snapshotSeq,
      afterSeq: req.query.afterSeq,
      includeAdminAudit: false,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "获取消息历史失败");
    return undefined;
  }
});

imRouter.post("/conversations/:id/attachments/token", async (req: UserAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { userId } = getUserAuth(req);
    const data = await createImAttachmentUploadToken({
      owner: `user:${userId}`,
      actorUserId: userId,
      conversationId: String(req.params.id ?? ""),
      kind: body.kind,
      fileName: body.fileName,
      fileSize: body.fileSize,
      mimeType: body.mimeType,
      isAdmin: false,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "申请聊天附件上传凭证失败");
    return undefined;
  }
});

imRouter.post("/conversations/:id/attachments/complete", async (req: UserAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { userId } = getUserAuth(req);
    const data = await completeImAttachmentUpload({
      owner: `user:${userId}`,
      actorUserId: userId,
      conversationId: String(req.params.id ?? ""),
      kind: body.kind,
      sessionId: body.sessionId,
      fileName: body.fileName,
      width: body.width,
      height: body.height,
      isOriginal: body.isOriginal,
      isAdmin: false,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "确认聊天附件上传失败");
    return undefined;
  }
});

imRouter.post("/conversations/:id/messages", async (req: UserAuthedRequest, res) => {
  try {
    assertNoForgedFields(req.body);
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { userId } = getUserAuth(req);
    const result = await sendImMessage({
      actorUserId: userId,
      conversationId: String(req.params.id ?? ""),
      clientMessageId: body.clientMessageId,
      content: body.content,
      messageType: body.messageType,
      payload: body.payload,
      fileId: body.fileId,
      isOriginal: body.isOriginal,
      senderOrigin: "pm",
    });
    if (!result.deduplicated) {
      void publishImMessage(result);
    }
    return res.json(
      ok({
        message: result.message,
        deduplicated: result.deduplicated,
      }),
    );
  } catch (error) {
    handleImRouteError(res, error, "发送消息失败");
    return undefined;
  }
});

imRouter.post("/conversations/:id/messages/:messageId/moderation", async (req: UserAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { userId } = getUserAuth(req);
    const result = await moderateImMessage({
      conversationId: String(req.params.id ?? ""),
      messageId: String(req.params.messageId ?? ""),
      action: body.action,
      actorUserId: userId,
      isAdmin: false,
      operatorLabel: `author:${userId}`,
    });
    if (result.changed) {
      void publishImMessageModeration(result);
    }
    return res.json(
      ok({
        conversationId: result.conversationId,
        messageId: result.messageId,
        seq: result.seq,
        action: result.action,
        visibility: result.visibility,
        lastMessage: result.authorLastMessage,
        changed: result.changed,
      }),
    );
  } catch (error) {
    handleImRouteError(res, error, "操作消息失败");
    return undefined;
  }
});

imRouter.post("/conversations/:id/read", async (req: UserAuthedRequest, res) => {
  try {
    assertNoForgedFields(req.body);
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { userId } = getUserAuth(req);
    const result = await markConversationRead({
      actorUserId: userId,
      conversationId: String(req.params.id ?? ""),
      throughSeq: body.throughSeq,
    });
    if (result.changed) {
      void publishImRead(result);
    }
    return res.json(
      ok({
        conversationId: result.conversationId,
        readSeq: result.readSeq,
        unreadCount: result.conversationUnreadCount,
        version: result.conversationUnreadVersion,
        totalUnread: result.totalUnread,
      }),
    );
  } catch (error) {
    handleImRouteError(res, error, "标记已读失败");
    return undefined;
  }
});

imRouter.get("/unread", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    return res.json(ok(await getUserUnreadSummary(userId)));
  } catch (error) {
    handleImRouteError(res, error, "读取未读数失败");
    return undefined;
  }
});

async function assertAuthorRoleForMute(actorUserId: string, targetUserId: string): Promise<void> {
  const settings = await readImSettings();
  if (resolveImRole(actorUserId, settings) !== "author") {
    throw new ImError("IM_FORBIDDEN", "仅作者可执行禁言操作", 403);
  }
  const target = targetUserId.trim();
  if (!target) {
    throw new ImError("IM_INVALID_PARAM", "缺少目标用户 ID", 400);
  }
  if (target === actorUserId) {
    throw new ImError("IM_FORBIDDEN", "不能禁言自己", 403);
  }
}

imRouter.get("/mutes/:userId", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const targetUserId = String(req.params.userId ?? "");
    await assertAuthorRoleForMute(userId, targetUserId);
    return res.json(ok(await getAdminUserMute(targetUserId)));
  } catch (error) {
    handleImRouteError(res, error, "读取用户禁言状态失败");
    return undefined;
  }
});

imRouter.put("/mutes/:userId", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const targetUserId = String(req.params.userId ?? "");
    await assertAuthorRoleForMute(userId, targetUserId);
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const data = await setAdminUserMute(
      targetUserId,
      { mutedUntil: body.mutedUntil, reason: body.reason },
      `author:${userId}`,
    );
    publishImMuteUpdated(data.userId, {
      muted: data.muted,
      mutedUntil: data.mutedUntil,
      forever: data.forever,
      reason: data.reason,
      updatedBy: data.updatedBy,
      updatedAt: data.updatedAt,
    });
    return res.json(ok(data, "用户禁言已更新"));
  } catch (error) {
    handleImRouteError(res, error, "禁言用户失败");
    return undefined;
  }
});

imRouter.delete("/mutes/:userId", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const targetUserId = String(req.params.userId ?? "");
    await assertAuthorRoleForMute(userId, targetUserId);
    const data = await removeAdminUserMute(targetUserId);
    publishImMuteUpdated(data.userId, {
      muted: false,
      mutedUntil: null,
      forever: false,
      reason: "",
    });
    return res.json(ok(data, "已解除用户禁言"));
  } catch (error) {
    handleImRouteError(res, error, "解除禁言失败");
    return undefined;
  }
});

imRouter.get("/users/:userId/detail", async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const settings = await readImSettings();
    if (resolveImRole(userId, settings) !== "author") {
      throw new ImError("IM_FORBIDDEN", "仅作者可查看用户详情", 403);
    }
    const targetUserId = String(req.params.userId ?? "");
    return res.json(ok(await getImUserDetail(targetUserId)));
  } catch (error) {
    handleImRouteError(res, error, "获取用户详情失败");
    return undefined;
  }
});
