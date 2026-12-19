import { ipcMain, type BrowserWindow, type IpcMainInvokeEvent } from "electron";
import type { NotificationCategory, NotificationListQuery } from "../../src/types/notification";
import {
  appealCredential20028,
  getNotificationDetail,
  getNotificationSummary,
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from "../system/notificationClient";

function assertMainWindowFrame(event: IpcMainInvokeEvent, getMainWindow: () => BrowserWindow | null) {
  if (event.sender !== getMainWindow()?.webContents || event.senderFrame !== event.sender.mainFrame) {
    throw new Error("仅允许主窗口调用站内通知接口");
  }
}

export function setupNotificationIpc(getMainWindow: () => BrowserWindow | null) {
  ipcMain.handle("notifications:summary", (event, fresh?: boolean) => {
    assertMainWindowFrame(event, getMainWindow);
    return getNotificationSummary(Boolean(fresh));
  });

  ipcMain.handle("notifications:list", (event, query?: NotificationListQuery) => {
    assertMainWindowFrame(event, getMainWindow);
    return listNotifications(query ?? {});
  });

  ipcMain.handle("notifications:detail", (event, payload: { id: string; markRead?: boolean }) => {
    assertMainWindowFrame(event, getMainWindow);
    return getNotificationDetail(payload?.id ?? "", payload?.markRead !== false);
  });

  ipcMain.handle("notifications:mark-read", (event, id: string) => {
    assertMainWindowFrame(event, getMainWindow);
    return markNotificationRead(id);
  });

  ipcMain.handle("notifications:mark-all-read", (event, category?: NotificationCategory | "all") => {
    assertMainWindowFrame(event, getMainWindow);
    return markAllNotificationsRead(category);
  });

  ipcMain.handle(
    "notifications:appeal-20028",
    (event, payload: string | { credentialId: string; notificationId?: string }) => {
      assertMainWindowFrame(event, getMainWindow);
      if (typeof payload === "string") {
        return appealCredential20028(payload);
      }
      return appealCredential20028(payload?.credentialId ?? "", payload?.notificationId);
    },
  );
}
