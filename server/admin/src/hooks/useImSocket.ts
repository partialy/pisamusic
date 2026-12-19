import { useCallback, useEffect, useRef, useState } from "react";
import { io, type Socket } from "socket.io-client";
import { getStoredToken } from "../auth/token";
import type {
  AdminImConfig,
  ImAttachmentPolicy,
  ImConversation,
  ImLastMessageSummary,
  ImMessage,
  ImMessageModerationAction,
  ImMessageType,
  ImMessageVisibility,
  ImMuteInfo,
  ImPeerProfile,
  ImSocketConnectionState,
  ImUnreadSummary,
} from "../types/im";

export interface ImAdminMessageEvent {
  conversationId: string;
  authorEpoch: number;
  message: ImMessage;
}

export interface ImAdminMessageUpdatedEvent {
  conversationId: string;
  authorEpoch: number;
  messageId: string;
  seq: number;
  action: ImMessageModerationAction;
  visibility: ImMessageVisibility;
  removeForViewer: boolean;
  message?: ImMessage | null;
  lastMessage: ImLastMessageSummary | null;
}

export interface ImAdminConversationUpdatedEvent {
  conversationId: string;
  authorEpoch: number;
  lastSeq: number;
  lastMessage: {
    seq: number;
    type: ImMessageType;
    preview: string;
    createdAt: number;
  } | null;
  updatedAt: number;
}

export interface ImAdminReadUpdatedEvent {
  conversationId: string;
  userId: string;
  readSeq: number;
  unreadCount: number;
  unreadVersion: number;
}

export interface ImAdminUnreadUpdatedEvent extends ImUnreadSummary {
  userId: string;
}

export interface ImAdminPresenceEvent {
  userId: string;
  online: boolean;
}

export interface ImAdminConfigChangedEvent {
  enabled: boolean;
  authorEpoch: number;
  configRevision: number;
  profileRevision: number;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  persistentWsEnabled?: boolean;
  systemNotificationEnabled?: boolean;
  systemNotificationStyle?: "heads_up" | "status_bar";
  systemNotificationBadgeEnabled?: boolean;
  systemNotificationHideContent?: boolean;
  attachmentPolicy?: ImAttachmentPolicy;
  author: ImPeerProfile | null;
}

export interface ImAdminProfileUpdatedEvent {
  authorEpoch: number;
  profileRevision: number;
  author: ImPeerProfile | null;
}

export interface ImAdminMuteUpdatedEvent {
  userId: string;
  mute: ImMuteInfo;
}

export interface ImAdminSyncAckData {
  config: AdminImConfig;
  conversations: ImConversation[];
  total: number;
  hasMore: boolean;
  onlineUserIds: string[];
}

export interface UseImSocketHandlers {
  onConnected?: (isReconnect: boolean) => void;
  onMessage?: (payload: ImAdminMessageEvent) => void;
  onMessageUpdated?: (payload: ImAdminMessageUpdatedEvent) => void;
  onConversationUpdated?: (payload: ImAdminConversationUpdatedEvent) => void;
  onReadUpdated?: (payload: ImAdminReadUpdatedEvent) => void;
  onUnreadUpdated?: (payload: ImAdminUnreadUpdatedEvent) => void;
  onPresence?: (payload: ImAdminPresenceEvent) => void;
  onConfigChanged?: (payload: ImAdminConfigChangedEvent) => void;
  onProfileUpdated?: (payload: ImAdminProfileUpdatedEvent) => void;
  onMuteUpdated?: (payload: ImAdminMuteUpdatedEvent) => void;
}

/**
 * Admin 专用 /im-admin Socket.IO 连接钩子：
 * - 仅在收件箱页面挂载时连接，离开页面立即断开（不受 PM 自动释放策略控制）。
 * - 强制 websocket transport + forceNew 独立连接。
 */
export function useImSocket(enabled: boolean, handlers: UseImSocketHandlers) {
  const [connectionState, setConnectionState] = useState<ImSocketConnectionState>(
    enabled ? "connecting" : "disconnected",
  );
  const [lastError, setLastError] = useState<string | null>(null);
  const socketRef = useRef<Socket | null>(null);
  const handlersRef = useRef(handlers);
  const hasConnectedOnceRef = useRef(false);

  handlersRef.current = handlers;

  useEffect(() => {
    if (!enabled) {
      setConnectionState("disconnected");
      return undefined;
    }

    const token = getStoredToken();
    if (!token) {
      setConnectionState("disconnected");
      setLastError("缺少管理员登录凭证");
      return undefined;
    }

    setConnectionState("connecting");
    setLastError(null);
    hasConnectedOnceRef.current = false;

    const socket = io("/im-admin", {
      path: "/socket.io",
      transports: ["websocket"],
      forceNew: true,
      reconnection: true,
      reconnectionDelay: 1000,
      reconnectionDelayMax: 15000,
      auth: { token },
    });
    socketRef.current = socket;

    socket.on("connect", () => {
      const isReconnect = hasConnectedOnceRef.current;
      hasConnectedOnceRef.current = true;
      setConnectionState("connected");
      setLastError(null);
      handlersRef.current.onConnected?.(isReconnect);
    });

    socket.on("disconnect", () => {
      setConnectionState("disconnected");
    });

    socket.on("connect_error", (err) => {
      setConnectionState("reconnecting");
      const msg = err?.message || "实时通道连接异常";
      setLastError(msg === "IM_UNAUTHORIZED" ? "管理员登录已失效，请重新登录" : msg);
      if (msg === "IM_UNAUTHORIZED") {
        socket.disconnect();
        setConnectionState("disconnected");
      }
    });

    socket.io.on("reconnect_attempt", () => {
      setConnectionState("reconnecting");
    });

    socket.on("im:message", (payload: ImAdminMessageEvent) => {
      handlersRef.current.onMessage?.(payload);
    });
    socket.on("im:message_updated", (payload: ImAdminMessageUpdatedEvent) => {
      handlersRef.current.onMessageUpdated?.(payload);
    });
    socket.on("im:conversation_updated", (payload: ImAdminConversationUpdatedEvent) => {
      handlersRef.current.onConversationUpdated?.(payload);
    });
    socket.on("im:read_updated", (payload: ImAdminReadUpdatedEvent) => {
      handlersRef.current.onReadUpdated?.(payload);
    });
    socket.on("im:unread_updated", (payload: ImAdminUnreadUpdatedEvent) => {
      handlersRef.current.onUnreadUpdated?.(payload);
    });
    socket.on("im:presence", (payload: ImAdminPresenceEvent) => {
      handlersRef.current.onPresence?.(payload);
    });
    socket.on("im:config_changed", (payload: ImAdminConfigChangedEvent) => {
      handlersRef.current.onConfigChanged?.(payload);
    });
    socket.on("im:profile_updated", (payload: ImAdminProfileUpdatedEvent) => {
      handlersRef.current.onProfileUpdated?.(payload);
    });
    socket.on("im:mute_updated", (payload: ImAdminMuteUpdatedEvent) => {
      handlersRef.current.onMuteUpdated?.(payload);
    });

    return () => {
      socket.removeAllListeners();
      socket.disconnect();
      if (socketRef.current === socket) {
        socketRef.current = null;
      }
      setConnectionState("disconnected");
    };
  }, [enabled]);

  const emitSync = useCallback((offset = 0, limit = 30): Promise<ImAdminSyncAckData | null> => {
    const socket = socketRef.current;
    if (!socket || !socket.connected) return Promise.resolve(null);
    return new Promise((resolve) => {
      socket.timeout(6000).emit(
        "im:sync",
        { offset, limit },
        (err: unknown, ack?: { success?: boolean; data?: ImAdminSyncAckData }) => {
          if (err || !ack?.success || !ack.data) {
            resolve(null);
            return;
          }
          resolve(ack.data);
        },
      );
    });
  }, []);

  const reconnect = useCallback(() => {
    const socket = socketRef.current;
    if (!socket) return;
    if (!socket.connected) {
      setConnectionState("connecting");
      socket.connect();
    }
  }, []);

  return {
    connectionState,
    lastError,
    emitSync,
    reconnect,
  };
}
