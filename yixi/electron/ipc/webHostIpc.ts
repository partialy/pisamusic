import { ipcMain, type BrowserWindow, type IpcMainEvent, type IpcMainInvokeEvent } from "electron";
import {
  executeHostSystemApi,
  fetchHostDownloadQuota,
  getMaskedHostUserProfile,
  getWebHostDarkMode,
  isActiveTrustedGuest,
  prepareWebHostUrl,
  setWebHostDarkMode,
  verifyHostAccessSignature,
} from "../webHost/webHostService";

let registered = false;

function assertMainWindowSender(
  event: IpcMainEvent | IpcMainInvokeEvent,
  getMainWindow: () => BrowserWindow | null,
) {
  const mainWin = getMainWindow();
  if (!mainWin || event.sender !== mainWin.webContents || event.senderFrame !== event.sender.mainFrame) {
    throw new Error("仅允许主窗口调用");
  }
  return mainWin;
}

export function setupWebHostIpc(getMainWindow: () => BrowserWindow | null) {
  if (registered) return;
  registered = true;

  ipcMain.handle("webhost:prepare-page", (event, rawUrl: string) => {
    assertMainWindowSender(event, getMainWindow);
    return prepareWebHostUrl(event.sender, String(rawUrl ?? ""));
  });

  ipcMain.handle("webhost:sync-theme", (event, isDark: boolean) => {
    assertMainWindowSender(event, getMainWindow);
    setWebHostDarkMode(Boolean(isDark));
    return true;
  });

  ipcMain.on("webhost:verify-host-access", (event, nonce: string) => {
    if (!isActiveTrustedGuest(event)) {
      event.returnValue = "";
      return;
    }
    event.returnValue = verifyHostAccessSignature(String(nonce ?? ""));
  });

  ipcMain.on("webhost:is-dark-mode", (event) => {
    if (!isActiveTrustedGuest(event)) {
      event.returnValue = false;
      return;
    }
    event.returnValue = getWebHostDarkMode();
  });

  ipcMain.on("webhost:open-login", (event) => {
    if (!isActiveTrustedGuest(event)) return;
    getMainWindow()?.webContents.send("webhost:open-login");
  });

  ipcMain.on("webhost:close", (event) => {
    if (!isActiveTrustedGuest(event)) return;
    getMainWindow()?.webContents.send("webhost:navigate-back");
  });

  ipcMain.on("webhost:navigate-back", (event) => {
    if (!isActiveTrustedGuest(event)) return;
    getMainWindow()?.webContents.send("webhost:navigate-back");
  });

  ipcMain.handle("webhost:get-user-profile", (event) => {
    if (!isActiveTrustedGuest(event)) {
      throw new Error("无权访问宿主账号信息");
    }
    return getMaskedHostUserProfile();
  });

  ipcMain.handle("webhost:fetch-download-quota", async (event) => {
    if (!isActiveTrustedGuest(event)) {
      return { ok: false, error: "无权查询下载配额" };
    }
    return fetchHostDownloadQuota();
  });

  ipcMain.handle(
    "webhost:request-system-api",
    async (event, payload: { method: string; path: string; bodyJson?: string }) => {
      if (!isActiveTrustedGuest(event)) {
        return { ok: false, httpStatus: 403, body: null, error: "无权访问宿主系统代理" };
      }
      return executeHostSystemApi({
        method: String(payload?.method ?? ""),
        path: String(payload?.path ?? ""),
        bodyJson: typeof payload?.bodyJson === "string" ? payload.bodyJson : undefined,
      });
    },
  );
}
