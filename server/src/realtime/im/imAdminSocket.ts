import type { ExtendedError, Namespace, Socket } from "socket.io";
import { readAdminUser } from "../../db/configStore";
import { verifyAdminToken } from "../../middleware/requireAdminJwt";
import { isMaintenanceMode } from "../../operations/maintenance";
import { isInstallationReady } from "../../services/setupService";
import { getAdminImConfig } from "../../services/im/imConfigService";
import { listAdminConversations } from "../../services/im/imConversationService";
import { imPresenceService } from "../../services/im/imPresenceService";
import { ImError } from "../../services/im/imTypes";
import { imClientEvents, type ImAck } from "./imEvents";
import { IM_ADMIN_INBOX_ROOM } from "./imPublisher";
import { assertValidImWsPayload, normalizeSocketToken } from "./imValidator";

type AckFn = (ack: ImAck) => void;

function authError(code: string): ExtendedError {
  return new Error(code);
}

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

export function registerImAdminNamespace(nsp: Namespace): void {
  // 显式挂载安装态与维护模式中间件
  nsp.use(async (_socket, next) => {
    if (isMaintenanceMode()) return next(authError("SERVICE_UNAVAILABLE"));
    try {
      if (!(await isInstallationReady())) return next(authError("SETUP_REQUIRED"));
      return next();
    } catch {
      return next(authError("SERVICE_UNAVAILABLE"));
    }
  });

  // 仅允许有效 Admin JWT 连接，拒绝普通用户 JWT
  nsp.use(async (socket, next) => {
    const token = normalizeSocketToken(socket.handshake.auth?.token ?? socket.handshake.headers?.authorization);
    const verified = await verifyAdminToken(token);
    if (!verified) {
      return next(authError("IM_UNAUTHORIZED"));
    }
    socket.data.adminUsername = verified.username;
    try {
      await socket.join(IM_ADMIN_INBOX_ROOM);
      return next();
    } catch {
      return next(authError("SERVICE_UNAVAILABLE"));
    }
  });

  nsp.on("connection", (socket: Socket) => {
    const adminUsername = String(socket.data.adminUsername ?? "");
    if (!adminUsername) {
      socket.disconnect(true);
      return;
    }

    socket.use(async (_packet, nextPacket) => {
      if (isMaintenanceMode()) {
        socket.disconnect(true);
        return;
      }
      try {
        if (!(await readAdminUser(adminUsername))) {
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
        const config = await getAdminImConfig();
        let conversations: Awaited<ReturnType<typeof listAdminConversations>> | null = null;
        if (config.authorUserId && !config.authorAccount?.banned && config.authorEpoch > 0) {
          conversations = await listAdminConversations({
            offset: record.offset ?? 0,
            limit: record.limit ?? 30,
          });
        }
        ackOk(ack, {
          config,
          conversations: conversations?.list ?? [],
          total: conversations?.total ?? 0,
          hasMore: conversations?.hasMore ?? false,
          onlineUserIds: imPresenceService.getOnlineUserIds(),
        });
      } catch (error) {
        ackError(ack, error);
      }
    });

    // Admin 写入统一走 HTTP /api/admin/im，/im-admin 仅负责实时更新订阅与快照同步
    socket.on(imClientEvents.send, (_payload: unknown, ack?: AckFn) => {
      ackError(ack, new ImError("IM_FORBIDDEN", "后台发送消息请通过 HTTP /api/admin/im 接口提交", 403));
    });
    socket.on(imClientEvents.read, (_payload: unknown, ack?: AckFn) => {
      ackError(ack, new ImError("IM_FORBIDDEN", "后台标记已读请通过 HTTP /api/admin/im 接口提交", 403));
    });
  });
}
