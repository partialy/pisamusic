import { Router, type NextFunction, type Request, type Response } from "express";
import { getUserAuth, requireUserJwt, type UserAuthedRequest } from "../middleware/requireUserJwt";
import { getUserImConfig } from "../services/im/imConfigService";
import {
  ensureAuthorConversationForUser,
  listUserConversations,
} from "../services/im/imConversationService";
import {
  listConversationMessages,
  sendImMessage,
} from "../services/im/imMessageService";
import {
  getUserUnreadSummary,
  markConversationRead,
} from "../services/im/imUnreadService";
import { publishImMessage, publishImRead } from "../realtime/im/imPublisher";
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
