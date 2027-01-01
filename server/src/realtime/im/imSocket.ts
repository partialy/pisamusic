import type { ExtendedError, Namespace, Socket } from "socket.io";
import { readUserAccountRestriction } from "../../db/userStore";
import { resolveUserPermissions } from "../../db/userPermissionStore";
import { verifyAccountSession } from "../../middleware/requireUserJwt";
import { isMaintenanceMode } from "../../operations/maintenance";
import { isInstallationReady } from "../../services/setupService";
import { isAccountBanned } from "../../services/userAccountPolicy";
import {
  getUserImConfig,
  readImSettings,
  readValidAuthorUser,
} from "../../services/im/imConfigService";
import { listUserConversations } from "../../services/im/imConversationService";
import { sendImMessage } from "../../services/im/imMessageService";
import { imPresenceService } from "../../services/im/imPresenceService";
import { getUserUnreadSummary, markConversationRead } from "../../services/im/imUnreadService";
import { ImError } from "../../services/im/imTypes";
import { imClientEvents, type ImAck } from "./imEvents";
import {
  imUserRoom,
  publishImMessage,
  publishImRead,
  publishImUserPresence,
} from "./imPublisher";
import { assertValidImWsPayload, normalizeSocketToken } from "./imValidator";

type AckFn = (ack: ImAck) => void;

function ackOk<T>(ack: AckFn | undefined, data: T, msg = "ok"): void {
  if (typeof ack === "function") {
    ack({ success: true, code: 0, msg, data });
  }
}

function ackError(ack: AckFn | undefined, error: unknown): void {
  if (typeof ack !== "function") return;
  if (error instanceof ImError) {
    ack({
      success: false,
      code: error.httpStatus,
      msg: error.message,
      errorCode: error.code,
      data: error.details ?? null,
    });
    return;
  }
  ack({
    success: false,
    code: 500,
    msg: error instanceof Error ? error.message : "服务端错误",
    errorCode: "INTERNAL_ERROR",
    data: null,
  });
}

function authError(code: string, data?: Record<string, unknown>): ExtendedError {
  const err: ExtendedError = new Error(code);
  if (data) err.data = data;
  return err;
}

export function registerImNamespace(nsp: Namespace): void {
  // 显式挂载安装态与维护模式中间件（根 Namespace 中间件不会自动继承）
  nsp.use(async (_socket, next) => {
    if (isMaintenanceMode()) return next(authError("SERVICE_UNAVAILABLE"));
    try {
      if (!(await isInstallationReady())) return next(authError("SETUP_REQUIRED"));
      return next();
    } catch {
      return next(authError("SERVICE_UNAVAILABLE"));
    }
  });

  // 用户 JWT 鉴权 + 封禁态 + IM 启用与作者可用校验（拒绝 Admin JWT 与访客）
  nsp.use(async (socket, next) => {
    const token = normalizeSocketToken(socket.handshake.auth?.token ?? socket.handshake.headers?.authorization);
    const session = await verifyAccountSession(token);
    if (!session) {
      return next(authError("IM_UNAUTHORIZED"));
    }
    if (session.ban) {
      return next(authError("ACCOUNT_BANNED", { banExpiresAt: session.ban.banExpiresAt }));
    }

    try {
      const [settings, permissions] = await Promise.all([
        readImSettings(),
        resolveUserPermissions(session.user.id),
      ]);
      if (session.user.id !== settings.authorUserId && !permissions.modules.contact_author) {
        return next(authError("IM_DISABLED"));
      }
      const author = await readValidAuthorUser(settings.authorUserId);
      if (!author || settings.authorEpoch <= 0) {
        return next(authError("IM_AUTHOR_UNAVAILABLE"));
      }
      const isAuthor = author.id === session.user.id;

      socket.data.imUserId = session.user.id;
      socket.data.imAuthorEpoch = settings.authorEpoch;
      socket.data.imIsAuthor = isAuthor;

      await socket.join(imUserRoom(session.user.id));

      // 再次核查封禁态，防并发封禁穿透
      const restriction = await readUserAccountRestriction(session.user.id);
      if (!restriction) return next(authError("IM_UNAUTHORIZED"));
      if (isAccountBanned(restriction)) {
        return next(authError("ACCOUNT_BANNED", { banExpiresAt: restriction.banExpiresAt }));
      }
      return next();
    } catch {
      return next(authError("SERVICE_UNAVAILABLE"));
    }
  });

  nsp.on("connection", (socket: Socket) => {
    const userId = String(socket.data.imUserId ?? "");
    if (!userId) {
      socket.disconnect(true);
      return;
    }

    // 单向在线态：仅统计并推送普通用户在线状态，不向普通用户推送作者在线状态
    const isAuthorAtConnect = Boolean(socket.data.imIsAuthor);
    if (!isAuthorAtConnect) {
      const presence = imPresenceService.markConnected(userId, socket.id);
      if (presence.becameOnline) {
        void publishImUserPresence(userId, true);
      }
    }

    // 每包校验维护态、账号封禁与 IM 开关
    socket.use(async (_packet, nextPacket) => {
      if (isMaintenanceMode()) {
        socket.disconnect(true);
        return;
      }
      try {
        const [restriction, permissions] = await Promise.all([
          readUserAccountRestriction(userId),
          resolveUserPermissions(userId),
        ]);
        if (!restriction || isAccountBanned(restriction) || (!isAuthorAtConnect && !permissions.modules.contact_author)) {
          socket.disconnect(true);
          return;
        }
        nextPacket();
      } catch {
        nextPacket(new Error("SERVICE_UNAVAILABLE"));
      }
    });

    socket.on(imClientEvents.sync, async (payload: unknown, ack?: AckFn) => {
      try {
        const record = assertValidImWsPayload(payload);
        const [config, unread, conversations] = await Promise.all([
          getUserImConfig(userId),
          getUserUnreadSummary(userId),
          listUserConversations(userId, {
            offset: record.offset ?? 0,
            limit: record.limit ?? 50,
            archived: false,
          }),
        ]);
        ackOk(ack, {
          config,
          unread,
          conversations: conversations.list,
          total: conversations.total,
          hasMore: conversations.hasMore,
        });
      } catch (error) {
        ackError(ack, error);
      }
    });

    socket.on(imClientEvents.send, async (payload: unknown, ack?: AckFn) => {
      try {
        const record = assertValidImWsPayload(payload);
        const result = await sendImMessage({
          actorUserId: userId,
          conversationId: String(record.conversationId ?? ""),
          clientMessageId: record.clientMessageId,
          content: record.content,
          messageType: record.messageType,
          payload: record.payload,
          fileId: record.fileId,
          isOriginal: record.isOriginal,
          senderOrigin: "pm",
        });
        ackOk(ack, {
          message: result.message,
          deduplicated: result.deduplicated,
        });
        if (!result.deduplicated) {
          void publishImMessage(result);
        }
      } catch (error) {
        ackError(ack, error);
      }
    });

    socket.on(imClientEvents.read, async (payload: unknown, ack?: AckFn) => {
      try {
        const record = assertValidImWsPayload(payload);
        const result = await markConversationRead({
          actorUserId: userId,
          conversationId: String(record.conversationId ?? ""),
          throughSeq: record.throughSeq,
        });
        ackOk(ack, {
          conversationId: result.conversationId,
          readSeq: result.readSeq,
          unreadCount: result.conversationUnreadCount,
          version: result.conversationUnreadVersion,
          totalUnread: result.totalUnread,
        });
        if (result.changed) {
          void publishImRead(result);
        }
      } catch (error) {
        ackError(ack, error);
      }
    });

    socket.on("disconnect", () => {
      const presence = imPresenceService.markDisconnected(userId, socket.id);
      if (presence.becameOffline) {
        void publishImUserPresence(userId, false);
      }
    });
  });
}
