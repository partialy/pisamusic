import { ipcMain, type BrowserWindow } from "electron";
import type { ImMessageModerationAction, ImMessageType } from "../../src/types/im";
import {
  ensureAuthorConversation,
  getImConfig,
  getImUnreadSummary,
  getImUserDetail,
  listImConversations,
  listImMessages,
  markImConversationReadHttp,
  moderateImMessage,
  muteImUser,
  sendImMessageHttp,
  unmuteImUser,
} from "./imClient";
import {
  handleImAttachmentFileAction,
  pickLocalFileForIm,
  uploadImAttachment,
  type ImUploadAttachmentInput,
} from "./imAttachmentService";
import {
  cacheImAuthorProfile,
  cacheImConversationPeers,
  closeImSocket,
  connectImSocket,
  emitImRead,
  emitImSend,
  emitImSync,
  initImSocketManager,
  isImSocketConnected,
  setImViewState,
  updateImNotificationPolicy,
} from "./imSocketManager";

let registered = false;

export function setupImIpc(getWindow: () => BrowserWindow | null): void {
  if (registered) return;
  registered = true;
  initImSocketManager(getWindow);

  ipcMain.handle("im:get-config", async () => {
    const cfg = await getImConfig();
    updateImNotificationPolicy({
      enabled: cfg.systemNotificationEnabled ?? true,
      hideContent: cfg.systemNotificationHideContent ?? false,
    });
    cacheImAuthorProfile(cfg.author);
    return cfg;
  });

  ipcMain.handle("im:ensure-author-conversation", async () => {
    const res = await ensureAuthorConversation();
    cacheImConversationPeers([res.conversation]);
    return res;
  });

  ipcMain.handle(
    "im:list-conversations",
    async (_event, params?: { offset?: number; limit?: number; archived?: boolean; keyword?: string }) => {
      const res = await listImConversations(params);
      cacheImConversationPeers(res.list);
      return res;
    },
  );

  ipcMain.handle(
    "im:list-messages",
    (
      _event,
      params: {
        conversationId: string;
        offset?: number;
        limit?: number;
        snapshotSeq?: number;
        afterSeq?: number;
      },
    ) => listImMessages(params),
  );

  ipcMain.handle(
    "im:send-message",
    async (
      _event,
      params: {
        conversationId: string;
        clientMessageId: string;
        content?: string;
        messageType?: ImMessageType;
        fileId?: string;
        isOriginal?: boolean;
      },
    ) => {
      if (isImSocketConnected()) {
        const ack = await emitImSend(params);
        if (ack.success && ack.data) return ack.data;
        if (ack.errorCode && ack.errorCode !== "SOCKET_DISCONNECTED" && ack.errorCode !== "SOCKET_TIMEOUT") {
          throw new Error(ack.msg || "发送消息失败");
        }
      }
      return sendImMessageHttp(params);
    },
  );

  ipcMain.handle(
    "im:moderate-message",
    (
      _event,
      params: { conversationId: string; messageId: string; action: ImMessageModerationAction },
    ) => moderateImMessage(params),
  );

  ipcMain.handle("im:mark-read", async (_event, params: { conversationId: string; throughSeq: number }) => {
    if (isImSocketConnected()) {
      const ack = await emitImRead(params.conversationId, params.throughSeq);
      if (ack.success && ack.data) return ack.data;
    }
    return markImConversationReadHttp(params.conversationId, params.throughSeq);
  });

  ipcMain.handle("im:get-unread", () => getImUnreadSummary());

  ipcMain.handle(
    "im:mute-user",
    (_event, params: { userId: string; mutedUntil?: number | null; reason?: string }) => muteImUser(params),
  );

  ipcMain.handle("im:unmute-user", (_event, userId: string) => unmuteImUser(userId));

  ipcMain.handle("im:get-user-detail", (_event, userId: string) => getImUserDetail(userId));

  ipcMain.handle("im:connect-socket", () => connectImSocket());

  ipcMain.handle("im:disconnect-socket", () => {
    closeImSocket();
    return true;
  });

  ipcMain.handle("im:sync-socket", (_event, params?: { offset?: number; limit?: number }) =>
    emitImSync(params?.offset ?? 0, params?.limit ?? 50),
  );

  ipcMain.on("im:set-view-state", (_event, payload: { modalOpen?: boolean; activeConversationId?: string }) => {
    setImViewState(payload ?? {});
  });

  ipcMain.handle("im:pick-file", () => pickLocalFileForIm());

  ipcMain.handle("im:upload-attachment", async (_event, input: ImUploadAttachmentInput) => {
    return uploadImAttachment(input, (percent) => {
      const win = getWindow();
      if (win && !win.isDestroyed()) {
        win.webContents.send("im:upload-progress", {
          uploadId: input.uploadId,
          conversationId: input.conversationId,
          percent,
        });
      }
    });
  });

  ipcMain.handle(
    "im:attachment-file-action",
    (
      _event,
      params: { url: string; fileName: string; fileId?: string; action: "open" | "reveal" | "save-as" },
    ) => handleImAttachmentFileAction(params),
  );
}
