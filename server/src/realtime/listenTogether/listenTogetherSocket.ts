import { normalizeListenTogetherQueueData } from "../../services/listenTogetherQueueService";
import { getAccessPolicyDefaults, PERMISSION_DENIED_MESSAGE } from "../../config/accessPolicy";
import { resolveUserPermissions } from "../../db/userPermissionStore";
import type { Server } from "socket.io";
import { getRoom, getUserSockets } from "../../db/listenTogetherStore";
import {
  changeListenTogetherSong,
  connectListenTogetherSocket,
  disconnectListenTogetherSocket,
  endListenTogether,
  joinListenTogetherRoom,
  kickListenTogetherMember,
  leaveListenTogetherRoom,
  pauseListenTogether,
  playListenTogether,
  seekListenTogether,
  syncListenTogetherRoom,
  transferListenTogetherHost,
  updateListenTogetherRoom,
} from "../../services/listenTogetherService";
import type { AuthedRealtimeSocket } from "../socketTypes";
import { listenTogetherClientEvents } from "./listenTogetherEvents";
import {
  ListenTogetherError,
  listenRoomName,
  type ListenTogetherAck,
  type ListenTogetherBroadcast,
} from "./listenTogetherTypes";

type AckFn = (response: ListenTogetherAck) => void;

type LeaveResult = Awaited<ReturnType<typeof leaveListenTogetherRoom>>;
const protectedEvents = new Set<string>(
  Object.values(listenTogetherClientEvents).filter((event) => event !== listenTogetherClientEvents.leave),
);

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function ackOk<T>(ack: AckFn | undefined, data: T, msg = "ok"): void {
  ack?.({ success: true, code: 0, msg, data });
}

function ackError(ack: AckFn | undefined, error: unknown): void {
  if (error instanceof ListenTogetherError) {
    ack?.({
      success: false,
      code: error.statusCode,
      msg: error.message,
      errorMsg: error.errorMsg,
      data: null,
    });
    return;
  }
  ack?.({
    success: false,
    code: 500,
    msg: error instanceof Error ? error.message : "服务端错误",
    errorMsg: "INTERNAL_ERROR",
    data: null,
  });
}

function roomIdFromPayload(payload: unknown): unknown {
  return isRecord(payload) ? payload.roomId : undefined;
}

function stringFromPayload(value: unknown): string {
  return typeof value === "string" ? value.trim() : "";
}

import {
  publishBroadcast,
  publishLeaveRoomResult,
} from "./listenTogetherPublisher";

function emitBroadcast(_io: Server, message: ListenTogetherBroadcast): void {
  publishBroadcast(message);
}

function emitBroadcastFromSocket(socket: AuthedRealtimeSocket, message: ListenTogetherBroadcast): void {
  socket.to(listenRoomName(message.roomId)).emit(message.event, message);
}

function broadcastLeaveResult(_io: Server, result: LeaveResult): void {
  publishLeaveRoomResult(result);
}

function registerRoomChangeEvent(
  io: Server,
  socket: AuthedRealtimeSocket,
  eventName: string,
  handler: (
    user: AuthedRealtimeSocket["data"]["user"],
    payload: unknown,
  ) => Promise<{
    broadcast?: ListenTogetherBroadcast;
    room: unknown;
    transitionId?: string;
    applied: boolean;
  }> | {
    broadcast?: ListenTogetherBroadcast;
    room: unknown;
    transitionId?: string;
    applied: boolean;
  },
): void {
  socket.on(eventName, async (payload: unknown, ack?: AckFn) => {
    try {
      const result = await handler(socket.data.user, payload);
      ackOk(ack, {
        room: result.room,
        transitionId: result.transitionId,
        applied: result.applied,
      });
      // 排除发送者，避免 host 自己 emit change_song / play / pause 后还收到自己的回声，
      // 触发 syncPlayerToRoom 在客户端做二次播放器同步，引发快速连点时两首歌反复跳动。
      // 发送者已经通过 ack(result.room) 拿到最新房间状态。
      if (result.broadcast) emitBroadcastFromSocket(socket, result.broadcast);
    } catch (error) {
      ackError(ack, error);
    }
  });
}

function registerQueueEvent(io: Server, socket: AuthedRealtimeSocket): void {
  socket.on(listenTogetherClientEvents.queue, (payload: unknown, ack?: AckFn) => {
    try {
      const body = isRecord(payload) ? payload : {};
      const roomId = stringFromPayload(body.roomId);
      const room = getRoom(roomId);
      if (!room) throw new ListenTogetherError("房间不存在", "ROOM_NOT_FOUND", 400);
      const member = room.members.find((item) => item.userId === socket.data.user.userId);
      if (!member) throw new ListenTogetherError("用户不在房间内", "NOT_IN_ROOM", 400);

      const data = normalizeListenTogetherQueueData(body.data, room, socket.data.user.userId);
      const targetUserId = stringFromPayload(data.targetUserId);
      if (targetUserId && !room.members.some((item) => item.userId === targetUserId)) {
        throw new ListenTogetherError("目标用户不在房间内", "TARGET_USER_NOT_FOUND", 400);
      }

      const message: ListenTogetherBroadcast = {
        event: "QUEUE_EVENT",
        roomId,
        serverTime: Date.now(),
        version: 0,
        data: {
          ...data,
          fromUserId: socket.data.user.userId,
        },
      };
      ackOk(ack, { serverTime: message.serverTime });
      if (targetUserId) {
        for (const socketId of getUserSockets(targetUserId)) {
          io.sockets.sockets.get(socketId)?.emit(message.event, message);
        }
      } else {
        emitBroadcastFromSocket(socket, message);
      }
    } catch (error) {
      ackError(ack, error);
    }
  });
}

export function registerListenTogetherSocket(io: Server, socket: AuthedRealtimeSocket): void {
  const user = socket.data.user;
  connectListenTogetherSocket(user.userId, socket.id);
  let checkedRevision: number | undefined;
  socket.use(async ([event, ...args], next) => {
    if (!protectedEvents.has(event)) return next();
    const defaults = getAccessPolicyDefaults();
    const needsFreshPermission = event === listenTogetherClientEvents.join || event === listenTogetherClientEvents.sync;
    if (!needsFreshPermission && (defaults.modules.listen_together || checkedRevision === defaults.revision)) return next();
    try {
      const permissions = await resolveUserPermissions(user.userId);
      if (!permissions.modules.listen_together) {
        throw new ListenTogetherError(PERMISSION_DENIED_MESSAGE, "NO_PERMISSION", 403);
      }
      if (!defaults.modules.listen_together) checkedRevision = defaults.revision;
      if (socket.connected) next();
    } catch (error) {
      const ack = args.at(-1);
      if (typeof ack === "function") ackError(ack as AckFn, error);
    }
  });

  socket.on(listenTogetherClientEvents.join, async (payload: unknown, ack?: AckFn) => {
    try {
      const result = (await joinListenTogetherRoom(user, roomIdFromPayload(payload)));
      const roomName = listenRoomName(result.room.roomId);
      socket.join(roomName);
      ackOk(ack, { room: result.room, serverTime: result.serverTime }, "加入成功");
      if (result.shouldBroadcast && result.broadcast) {
        emitBroadcastFromSocket(socket, result.broadcast);
      }
    } catch (error) {
      ackError(ack, error);
    }
  });

  socket.on(listenTogetherClientEvents.leave, async (payload: unknown, ack?: AckFn) => {
    try {
      const result = (await leaveListenTogetherRoom(user.userId, roomIdFromPayload(payload)));
      ackOk(ack, null, "离开成功");
      broadcastLeaveResult(io, result);
    } catch (error) {
      ackError(ack, error);
    }
  });

  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.play, playListenTogether);
  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.pause, pauseListenTogether);
  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.changeSong, changeListenTogetherSong);
  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.seek, seekListenTogether);
  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.ended, endListenTogether);
  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.updateRoom, updateListenTogetherRoom);
  registerRoomChangeEvent(io, socket, listenTogetherClientEvents.transferHost, transferListenTogetherHost);
  registerQueueEvent(io, socket);

  socket.on(listenTogetherClientEvents.sync, async (payload: unknown, ack?: AckFn) => {
    try {
      const result = (await syncListenTogetherRoom(user, roomIdFromPayload(payload)));
      socket.join(listenRoomName(result.room.roomId));
      ackOk(ack, { room: result.room, serverTime: result.serverTime });
      if (result.broadcast) emitBroadcastFromSocket(socket, result.broadcast);
    } catch (error) {
      ackError(ack, error);
    }
  });

  socket.on(listenTogetherClientEvents.kickMember, async (payload: unknown, ack?: AckFn) => {
    try {
      const result = (await kickListenTogetherMember(user, payload));
      ackOk(ack, null, "已移出成员");
      broadcastLeaveResult(io, result);
    } catch (error) {
      ackError(ack, error);
    }
  });

  socket.on("disconnect", () => {
    disconnectListenTogetherSocket(user.userId, socket.id, (result) => {
      if (result) broadcastLeaveResult(io, result);
    });
  });
}
