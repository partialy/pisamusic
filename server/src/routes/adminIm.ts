import { Router, type NextFunction, type Request, type Response } from "express";
import { getAdminAuth, type AdminAuthedRequest } from "../middleware/requireAdminJwt";
import {
  getAdminImConfig,
  updateAdminImConfig,
} from "../services/im/imConfigService";
import {
  completeImAttachmentUpload,
  createImAttachmentUploadToken,
} from "../services/im/imAttachmentService";
import {
  assertAdminConversationScope,
  listAdminConversations,
} from "../services/im/imConversationService";
import {
  listConversationMessages,
  moderateImMessage,
  sendImMessage,
} from "../services/im/imMessageService";
import {
  getAdminUserMute,
  listAdminUserMutes,
  removeAdminUserMute,
  setAdminUserMute,
} from "../services/im/imMuteService";
import {
  completeImOfficialAvatarUpload,
  createImOfficialAvatarToken,
  getImUserDetail,
} from "../services/im/imProfileService";
import { markConversationRead } from "../services/im/imUnreadService";
import {
  publishImConfigChanged,
  publishImMessage,
  publishImMessageModeration,
  publishImMuteUpdated,
  publishImRead,
} from "../realtime/im/imPublisher";
import { ImError } from "../services/im/imTypes";
import { ok } from "../types/response";
import { handleImRouteError } from "./im";

export const adminImRouter = Router();

function noStore(_req: Request, res: Response, next: NextFunction): void {
  res.setHeader("Cache-Control", "no-store");
  next();
}

function assertNoForgedAdminSender(body: unknown): void {
  if (!body || typeof body !== "object") return;
  const record = body as Record<string, unknown>;
  for (const key of ["senderUserId", "recipientUserId", "authorUserId", "role"]) {
    if (record[key] !== undefined) {
      throw new ImError("IM_FORBIDDEN", `不允许在消息请求中指定 ${key}`, 403);
    }
  }
}

adminImRouter.use(noStore);

adminImRouter.get("/config", async (_req, res) => {
  try {
    return res.json(ok(await getAdminImConfig()));
  } catch (error) {
    handleImRouteError(res, error, "读取即时通讯配置失败");
    return undefined;
  }
});

adminImRouter.put("/config", async (req: AdminAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { username } = getAdminAuth(req);
    const result = await updateAdminImConfig(
      {
        expectedRevision: body.expectedRevision,
        enabled: body.enabled,
        authorUserId: body.authorUserId,
        confirmRebind: body.confirmRebind,
        clearProfileOverridesOnRebind: body.clearProfileOverridesOnRebind,
        officialNicknameOverride: body.officialNicknameOverride,
        officialAvatarFileId: body.officialAvatarFileId,
        autoReleaseEnabled: body.autoReleaseEnabled,
        releaseDelaySeconds: body.releaseDelaySeconds,
        maxTextLength: body.maxTextLength,
        sendPerMinute: body.sendPerMinute,
        authorPersistentWsEnabled: body.authorPersistentWsEnabled,
        systemNotificationEnabled: body.systemNotificationEnabled,
        systemNotificationStyle: body.systemNotificationStyle,
        systemNotificationBadgeEnabled: body.systemNotificationBadgeEnabled,
        systemNotificationHideContent: body.systemNotificationHideContent,
        imageMaxSizeBytes: body.imageMaxSizeBytes,
        fileMaxSizeBytes: body.fileMaxSizeBytes,
        attachmentFilterMode: body.attachmentFilterMode,
        attachmentFilterTypes: body.attachmentFilterTypes,
      },
      username,
    );
    publishImConfigChanged(result);
    return res.json(ok(result.config, "即时通讯配置已保存"));
  } catch (error) {
    handleImRouteError(res, error, "保存即时通讯配置失败");
    return undefined;
  }
});

adminImRouter.post("/config/official-avatar/token", async (req: AdminAuthedRequest, res) => {
  try {
    const owner = `admin:${getAdminAuth(req).username}`;
    return res.json(ok(await createImOfficialAvatarToken(req.body, owner)));
  } catch (error) {
    handleImRouteError(res, error, "申请官方头像上传凭证失败");
    return undefined;
  }
});

adminImRouter.post("/config/official-avatar/complete", async (req: AdminAuthedRequest, res) => {
  try {
    const owner = `admin:${getAdminAuth(req).username}`;
    return res.json(ok(await completeImOfficialAvatarUpload(req.body, owner), "官方头像已上传"));
  } catch (error) {
    handleImRouteError(res, error, "确认官方头像上传失败");
    return undefined;
  }
});

adminImRouter.get("/conversations", async (req, res) => {
  try {
    const data = await listAdminConversations({
      offset: req.query.offset,
      limit: req.query.limit,
      keyword: req.query.keyword,
      filter: req.query.filter,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "获取作者收件箱列表失败");
    return undefined;
  }
});

adminImRouter.get("/conversations/:id/messages", async (req, res) => {
  try {
    const conversationId = String(req.params.id ?? "");
    const { authorUserId } = await assertAdminConversationScope(conversationId);
    const data = await listConversationMessages({
      actorUserId: authorUserId,
      conversationId,
      offset: req.query.offset,
      limit: req.query.limit,
      snapshotSeq: req.query.snapshotSeq,
      afterSeq: req.query.afterSeq,
      includeAdminAudit: true,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "获取会话消息历史失败");
    return undefined;
  }
});

adminImRouter.post("/conversations/:id/attachments/token", async (req: AdminAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const conversationId = String(req.params.id ?? "");
    const { username } = getAdminAuth(req);
    const { authorUserId } = await assertAdminConversationScope(conversationId);
    const data = await createImAttachmentUploadToken({
      owner: `admin:${username}`,
      actorUserId: authorUserId,
      conversationId,
      kind: body.kind,
      fileName: body.fileName,
      fileSize: body.fileSize,
      mimeType: body.mimeType,
      isAdmin: true,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "申请聊天附件上传凭证失败");
    return undefined;
  }
});

adminImRouter.post("/conversations/:id/attachments/complete", async (req: AdminAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const conversationId = String(req.params.id ?? "");
    const { username } = getAdminAuth(req);
    const { authorUserId } = await assertAdminConversationScope(conversationId);
    const data = await completeImAttachmentUpload({
      owner: `admin:${username}`,
      actorUserId: authorUserId,
      conversationId,
      kind: body.kind,
      sessionId: body.sessionId,
      fileName: body.fileName,
      width: body.width,
      height: body.height,
      isOriginal: body.isOriginal,
      isAdmin: true,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "确认聊天附件上传失败");
    return undefined;
  }
});

adminImRouter.post("/conversations/:id/messages", async (req: AdminAuthedRequest, res) => {
  try {
    assertNoForgedAdminSender(req.body);
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const conversationId = String(req.params.id ?? "");
    const { username } = getAdminAuth(req);
    const { authorUserId } = await assertAdminConversationScope(conversationId);
    const result = await sendImMessage({
      actorUserId: authorUserId,
      conversationId,
      clientMessageId: body.clientMessageId,
      content: body.content,
      messageType: body.messageType,
      payload: body.payload,
      fileId: body.fileId,
      isOriginal: body.isOriginal,
      senderOrigin: "admin",
      adminOperatorId: username,
      adminOperatorUsername: username,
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
    handleImRouteError(res, error, "发送回复失败");
    return undefined;
  }
});

adminImRouter.post("/conversations/:id/messages/:messageId/moderation", async (req: AdminAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const conversationId = String(req.params.id ?? "");
    const { username } = getAdminAuth(req);
    const result = await moderateImMessage({
      conversationId,
      messageId: String(req.params.messageId ?? ""),
      action: body.action,
      actorUserId: null,
      isAdmin: true,
      operatorLabel: `admin:${username}`,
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

adminImRouter.post("/conversations/:id/read", async (req, res) => {
  try {
    assertNoForgedAdminSender(req.body);
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const conversationId = String(req.params.id ?? "");
    const { authorUserId } = await assertAdminConversationScope(conversationId);
    const result = await markConversationRead({
      actorUserId: authorUserId,
      conversationId,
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
    handleImRouteError(res, error, "标记会话已读失败");
    return undefined;
  }
});

adminImRouter.get("/mutes", async (req, res) => {
  try {
    const data = await listAdminUserMutes({
      keyword: req.query.keyword,
      activeOnly: req.query.activeOnly,
      offset: req.query.offset,
      limit: req.query.limit,
    });
    return res.json(ok(data));
  } catch (error) {
    handleImRouteError(res, error, "获取禁言名单失败");
    return undefined;
  }
});

adminImRouter.get("/mutes/:userId", async (req, res) => {
  try {
    return res.json(ok(await getAdminUserMute(String(req.params.userId ?? ""))));
  } catch (error) {
    handleImRouteError(res, error, "读取用户禁言状态失败");
    return undefined;
  }
});

adminImRouter.put("/mutes/:userId", async (req: AdminAuthedRequest, res) => {
  try {
    const body = (req.body && typeof req.body === "object" ? req.body : {}) as Record<string, unknown>;
    const { username } = getAdminAuth(req);
    const data = await setAdminUserMute(
      String(req.params.userId ?? ""),
      { mutedUntil: body.mutedUntil, reason: body.reason },
      username,
    );
    publishImMuteUpdated(data.userId, {
      muted: data.muted,
      mutedUntil: data.mutedUntil,
      forever: data.forever,
      reason: data.reason,
      updatedBy: data.updatedBy,
      updatedAt: data.updatedAt,
    });
    return res.json(ok(data, "用户 IM 禁言已更新"));
  } catch (error) {
    handleImRouteError(res, error, "更新用户禁言失败");
    return undefined;
  }
});

adminImRouter.delete("/mutes/:userId", async (req, res) => {
  try {
    const data = await removeAdminUserMute(String(req.params.userId ?? ""));
    publishImMuteUpdated(data.userId, {
      muted: false,
      mutedUntil: null,
      forever: false,
      reason: "",
    });
    return res.json(ok(data, "已解除用户 IM 禁言"));
  } catch (error) {
    handleImRouteError(res, error, "解除用户禁言失败");
    return undefined;
  }
});

adminImRouter.get("/users/:userId/detail", async (req, res) => {
  try {
    return res.json(ok(await getImUserDetail(String(req.params.userId ?? ""))));
  } catch (error) {
    handleImRouteError(res, error, "获取用户详情失败");
    return undefined;
  }
});
