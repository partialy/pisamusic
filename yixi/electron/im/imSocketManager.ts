import { Notification, type BrowserWindow } from "electron";
import { io, type Socket } from "socket.io-client";
import {
  IM_FATAL_CONNECT_ERRORS,
  type ImConnectionEvent,
  type ImConversationDto,
  type ImInAppNotifyPayload,
  type ImMarkReadResultDto,
  type ImMessageDto,
  type ImPeerProfile,
  type ImSendMessageResultDto,
  type ImServerPushEvent,
  type ImSocketAck,
  type ImSyncAckData,
} from "../../src/types/im";
import { getServiceDiscoverySnapshot } from "../system/serviceDiscovery";
import { getAccountSession } from "../system/systemClient";
import { logger } from "../utils/logger";
import {
  normalizeImConfig,
  normalizeImConversation,
  normalizeImMessage,
  normalizeImPeerProfile,
} from "./imClient";

const ACK_TIMEOUT_MS = 10_000;

let getMainWindow: () => BrowserWindow | null = () => null;
let socket: Socket | null = null;
let connectedUserId = "";
let viewState = {
  modalOpen: false,
  activeConversationId: "",
};
let notifyConfig = {
  enabled: true,
  hideContent: false,
};
interface CachedPeerMeta {
  displayName: string;
  avatarUrl: string;
  isOfficial: boolean;
}

const peerMetaCache = new Map<string, CachedPeerMeta>();
let authorFallbackMeta: CachedPeerMeta | null = null;

export function initImSocketManager(windowGetter: () => BrowserWindow | null): void {
  getMainWindow = windowGetter;
}

export function setImViewState(next: { modalOpen?: boolean; activeConversationId?: string }): void {
  if (typeof next.modalOpen === "boolean") viewState.modalOpen = next.modalOpen;
  if (typeof next.activeConversationId === "string") {
    viewState.activeConversationId = next.activeConversationId;
  }
}

export function updateImNotificationPolicy(next: { enabled?: boolean; hideContent?: boolean }): void {
  if (typeof next.enabled === "boolean") notifyConfig.enabled = next.enabled;
  if (typeof next.hideContent === "boolean") notifyConfig.hideContent = next.hideContent;
}

export function cacheImAuthorProfile(author?: ImPeerProfile | null): void {
  if (!author) return;
  authorFallbackMeta = {
    displayName: author.displayName || "作者",
    avatarUrl: author.avatarUrl || "",
    isOfficial: Boolean(author.isOfficial),
  };
}

export function cacheImConversationPeers(list: ImConversationDto[]): void {
  for (const conv of list) {
    if (conv.id && conv.peerProfile) {
      peerMetaCache.set(conv.id, {
        displayName: conv.peerProfile.displayName || "联系作者",
        avatarUrl: conv.peerProfile.avatarUrl || "",
        isOfficial: Boolean(conv.peerProfile.isOfficial),
      });
    }
  }
}

function pushToRenderer(channel: string, payload: unknown): void {
  const win = getMainWindow();
  if (!win || win.isDestroyed()) return;
  win.webContents.send(channel, payload);
}

function pushConnection(event: ImConnectionEvent): void {
  pushToRenderer("im:connection", event);
}

function pushServerEvent(payload: ImServerPushEvent): void {
  pushToRenderer("im:event", payload);
}

function parseConnectError(error: unknown): { code: string | null; message: string } {
  if (!error) return { code: null, message: "实时连接失败" };
  const rawMsg = error instanceof Error ? error.message : String(error);
  const trimmed = rawMsg.trim();
  if (/^[A-Z0-9_]{3,40}$/.test(trimmed)) {
    return { code: trimmed, message: trimmed };
  }
  return { code: null, message: trimmed || "实时连接失败" };
}

function dispatchIncomingMessageNotification(conversationId: string, message: ImMessageDto): void {
  if (!notifyConfig.enabled) return;
  if (!connectedUserId || message.senderUserId === connectedUserId) return;

  const win = getMainWindow();
  const isAppActive = Boolean(
    win &&
      !win.isDestroyed() &&
      win.isVisible() &&
      !win.isMinimized() &&
      win.isFocused(),
  );

  const activelyViewing = isAppActive && viewState.modalOpen && viewState.activeConversationId === conversationId;
  if (activelyViewing) return;

  const peerMeta = peerMetaCache.get(conversationId) ?? authorFallbackMeta;
  const senderTitle = peerMeta?.displayName || "联系作者";
  let body = "收到一条新消息";
  if (!notifyConfig.hideContent) {
    if (message.messageType === "image") {
      body = message.payload?.isOriginal ? "[原图]" : "[图片]";
    } else if (message.messageType === "file") {
      body = `[文件] ${message.payload?.fileName || "新文件"}`;
    } else if (message.content?.trim()) {
      body = message.content.trim().slice(0, 80);
    }
  }

  // 窗口处于激活态时，仅弹出 App 内 notification，不弹 Windows 系统通知
  if (isAppActive) {
    const payload: ImInAppNotifyPayload = {
      conversationId,
      messageId: message.id || message.clientMessageId,
      senderName: senderTitle,
      senderAvatar: peerMeta?.avatarUrl || "",
      isOfficial: Boolean(peerMeta?.isOfficial),
      preview: body,
      createdAt: message.createdAt || Date.now(),
    };
    pushToRenderer("im:in-app-notify", payload);
    return;
  }

  if (!Notification.isSupported()) return;

  try {
    const notification = new Notification({
      title: senderTitle,
      body,
    });
    notification.on("click", () => {
      const targetWin = getMainWindow();
      if (targetWin && !targetWin.isDestroyed()) {
        if (targetWin.isMinimized()) targetWin.restore();
        targetWin.show();
        targetWin.focus();
      }
      pushToRenderer("im:open-conversation", { conversationId });
    });
    notification.show();
  } catch (err) {
    logger.warn("im desktop notification failed", {
      error: err instanceof Error ? err.message : String(err),
    });
  }
}

export function connectImSocket(): { ok: boolean; msg?: string } {
  const session = getAccountSession();
  if (!session.loggedIn || !session.token) {
    return { ok: false, msg: "请先登录账号" };
  }
  if (socket && connectedUserId === session.user.id && socket.connected) {
    return { ok: true };
  }

  closeImSocket();
  connectedUserId = session.user.id;
  pushConnection({ type: "connecting" });

  const baseUrl = getServiceDiscoverySnapshot().realtimeBaseUrl.replace(/\/+$/, "");
  const client = io(`${baseUrl}/im`, {
    transports: ["websocket"],
    auth: { token: `Bearer ${session.token}` },
    reconnection: true,
    reconnectionAttempts: Infinity,
    reconnectionDelay: 1500,
    reconnectionDelayMax: 15_000,
    forceNew: true,
  });

  client.on("connect", () => {
    if (socket !== client) return;
    pushConnection({ type: "connected" });
  });

  client.on("disconnect", (reason) => {
    if (socket !== client) return;
    pushConnection({ type: "disconnected", reason: String(reason ?? "") });
  });

  client.io.on("reconnect_attempt", () => {
    if (socket !== client) return;
    pushConnection({ type: "reconnecting" });
  });

  client.on("connect_error", (err) => {
    if (socket !== client) return;
    const { code, message } = parseConnectError(err);
    const fatal = Boolean(code && IM_FATAL_CONNECT_ERRORS.has(code));
    if (fatal) {
      closeImSocket();
    }
    pushConnection({ type: "connect-error", errorCode: code, message, fatal });
  });

  client.on("im:message", (payload: { conversationId: string; authorEpoch: number; message: ImMessageDto }) => {
    if (socket !== client || !payload?.message) return;
    const normalized = {
      ...payload,
      message: normalizeImMessage(payload.message),
    };
    pushServerEvent({ event: "im:message", data: normalized });
    dispatchIncomingMessageNotification(normalized.conversationId, normalized.message);
  });

  client.on("im:message_updated", (payload: any) => {
    if (socket !== client || !payload) return;
    pushServerEvent({
      event: "im:message_updated",
      data: {
        ...payload,
        message: payload.message ? normalizeImMessage(payload.message) : payload.message,
      },
    });
  });

  client.on("im:conversation_updated", (payload: any) => {
    if (socket !== client || !payload) return;
    pushServerEvent({ event: "im:conversation_updated", data: payload });
  });

  client.on("im:read_updated", (payload: any) => {
    if (socket !== client || !payload) return;
    pushServerEvent({ event: "im:read_updated", data: payload });
  });

  client.on("im:unread_updated", (payload: any) => {
    if (socket !== client || !payload) return;
    pushServerEvent({ event: "im:unread_updated", data: payload });
  });

  client.on("im:presence", (payload: any) => {
    if (socket !== client || !payload) return;
    pushServerEvent({ event: "im:presence", data: payload });
  });

  client.on("im:config_changed", (payload: any) => {
    if (socket !== client || !payload) return;
    if (typeof payload.systemNotificationEnabled === "boolean") {
      notifyConfig.enabled = payload.systemNotificationEnabled;
    }
    if (typeof payload.systemNotificationHideContent === "boolean") {
      notifyConfig.hideContent = payload.systemNotificationHideContent;
    }
    const normalizedAuthor = normalizeImPeerProfile(payload.author);
    cacheImAuthorProfile(normalizedAuthor);
    pushServerEvent({
      event: "im:config_changed",
      data: {
        ...payload,
        author: normalizedAuthor,
      },
    });
  });

  client.on("im:profile_updated", (payload: any) => {
    if (socket !== client || !payload) return;
    const normalizedAuthor = normalizeImPeerProfile(payload.author);
    cacheImAuthorProfile(normalizedAuthor);
    pushServerEvent({
      event: "im:profile_updated",
      data: {
        ...payload,
        author: normalizedAuthor,
      },
    });
  });

  client.on("im:mute_updated", (payload: any) => {
    if (socket !== client || !payload) return;
    pushServerEvent({ event: "im:mute_updated", data: payload });
  });

  socket = client;
  return { ok: true };
}

export function closeImSocket(): void {
  if (socket) {
    socket.removeAllListeners();
    socket.io.removeAllListeners();
    socket.disconnect();
    socket = null;
  }
  connectedUserId = "";
}

export function isImSocketConnected(): boolean {
  return socket?.connected === true;
}

function emitWithAck<T>(event: string, body: Record<string, unknown>): Promise<ImSocketAck<T>> {
  const current = socket;
  if (!current || !current.connected) {
    return Promise.resolve({
      success: false,
      code: 0,
      msg: "实时连接未建立",
      errorCode: "SOCKET_DISCONNECTED",
      data: null,
    });
  }
  return new Promise<ImSocketAck<T>>((resolve) => {
    let settled = false;
    const timer = setTimeout(() => {
      if (settled) return;
      settled = true;
      resolve({
        success: false,
        code: 0,
        msg: "请求超时",
        errorCode: "SOCKET_TIMEOUT",
        data: null,
      });
    }, ACK_TIMEOUT_MS);

    current.emit(event, body, (ack: ImSocketAck<T>) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      resolve(
        ack && typeof ack === "object"
          ? ack
          : { success: false, code: 500, msg: "无效响应", errorCode: "INTERNAL_ERROR", data: null },
      );
    });
  });
}

export async function emitImSync(offset = 0, limit = 50): Promise<ImSocketAck<ImSyncAckData>> {
  const ack = await emitWithAck<ImSyncAckData>("im:sync", { offset, limit });
  if (ack.success && ack.data) {
    const config = normalizeImConfig(ack.data.config);
    const conversations = (ack.data.conversations ?? []).map(normalizeImConversation);
    updateImNotificationPolicy({
      enabled: config.systemNotificationEnabled ?? true,
      hideContent: config.systemNotificationHideContent ?? false,
    });
    cacheImAuthorProfile(config.author);
    cacheImConversationPeers(conversations);
    return {
      ...ack,
      data: {
        ...ack.data,
        config,
        conversations,
      },
    };
  }
  return ack;
}

export async function emitImSend(params: {
  conversationId: string;
  clientMessageId: string;
  content?: string;
  messageType?: string;
  fileId?: string;
  isOriginal?: boolean;
}): Promise<ImSocketAck<ImSendMessageResultDto>> {
  const ack = await emitWithAck<ImSendMessageResultDto>("im:send", {
    conversationId: params.conversationId,
    clientMessageId: params.clientMessageId,
    content: params.content ?? "",
    messageType: params.messageType ?? "text",
    ...(params.fileId ? { fileId: params.fileId } : {}),
    ...(typeof params.isOriginal === "boolean" ? { isOriginal: params.isOriginal } : {}),
  });
  if (ack.success && ack.data?.message) {
    return {
      ...ack,
      data: {
        ...ack.data,
        message: normalizeImMessage(ack.data.message),
      },
    };
  }
  return ack;
}

export async function emitImRead(
  conversationId: string,
  throughSeq: number,
): Promise<ImSocketAck<ImMarkReadResultDto>> {
  return emitWithAck<ImMarkReadResultDto>("im:read", {
    conversationId,
    throughSeq,
  });
}
