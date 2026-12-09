import { app, BrowserWindow, ipcMain, shell } from "electron";
import { parseAction } from "../../src/action/protocol";
import { LISTEN_TOGETHER_INVITE_CHANNEL } from "../listenTogether/listenTogetherInviteCoordinator";
import { isTrustedActionDocument } from "../../src/action/trustedOrigins";
import { readTrustedActionOrigins, registerStandaloneActionWindow, resolveActionOnlyPreloadPath, isTrustedPisaH5UrlString } from "../webHost/webHostService";

let registered = false;

type OpenUrlPayload = {
  url?: string;
  mode?: "window" | "external";
};

export function setupWindowIpc(getMainWindow: () => BrowserWindow | null) {
  if (registered) return;
  registered = true;

  ipcMain.on("window:minimize", () => {
    getMainWindow()?.minimize();
  });

  ipcMain.on("window:maximize-toggle", () => {
    const win = getMainWindow();
    if (!win) return;
    if (win.isMaximized()) {
      win.unmaximize();
    } else {
      win.maximize();
    }
  });

  ipcMain.on("window:close", () => {
    getMainWindow()?.close();
  });

  ipcMain.on("window:hide", () => {
    const win = getMainWindow();
    win?.hide();
    win?.webContents.send("window:hide");
  });

  ipcMain.on("window:reload", () => {
    getMainWindow()?.reload();
  });

  ipcMain.on("window:restart-app", () => {
    app.relaunch();
    app.quit();
  });

  ipcMain.on("window:dev-tools", () => {
    getMainWindow()?.webContents.openDevTools();
  });

  ipcMain.handle("window:open-url", async (_event, payload: OpenUrlPayload) => {
    const url = normalizeHttpUrl(payload?.url);
    if (!url) {
      throw new Error("仅支持打开 http/https 链接");
    }

    if (payload?.mode === "external") {
      await shell.openExternal(url);
      return true;
    }

    if (isTrustedPisaH5UrlString(url)) {
      getMainWindow()?.webContents.send("webhost:open-in-app", { url, title: "PisaMusic" });
      return true;
    }

    const win = new BrowserWindow({
      width: 1120,
      height: 760,
      minWidth: 720,
      minHeight: 520,
      title: "PisaMusic",
      autoHideMenuBar: true,
      parent: getMainWindow() ?? undefined,
      webPreferences: {
        contextIsolation: true,
        nodeIntegration: false,
        sandbox: true,
      },
    });
    win.webContents.setWindowOpenHandler(({ url: targetUrl }) => {
      const safeUrl = normalizeHttpUrl(targetUrl);
      if (safeUrl) {
        void shell.openExternal(safeUrl);
      }
      return { action: "deny" };
    });
    await win.loadURL(url);
    return true;
  });

  ipcMain.handle("window:execute-action", async (event, uri: unknown) => {
    const host = getMainWindow();
    if (!host || host.isDestroyed() || event.sender !== host.webContents || event.senderFrame !== host.webContents.mainFrame) {
      throw new Error("窗口动作来源未授权");
    }
    if (typeof uri !== "string") throw new Error("动作无效");
    const action = parseAction(uri);
    if (action.operation === "open_url") {
      const {url: rawUrl, mode, title} = action.params;
      const url = normalizeActionWebUrl(rawUrl);
      if (!url) throw new Error("仅支持 HTTP 或 HTTPS 网页地址");
      if (mode === "browser") {
        await shell.openExternal(url);
        return true;
      }
      // 业务 H5 必须使用带数据桥接的主窗口容器，独立动作窗口仅提供动作桥接。
      if (isTrustedPisaH5UrlString(url)) {
        host.webContents.send("webhost:open-in-app", { url, title: title?.trim() || "PisaMusic" });
        return true;
      }
      return openActionWindow(url, getMainWindow, mode === "header", title);
    }
    if (action.operation === "join_room") {
      // Reuse the existing invite UI and its login/switch-room confirmation.
      host.webContents.send(LISTEN_TOGETHER_INVITE_CHANNEL, {type:"listen-together-join",roomId:action.params.room_id});
      return true;
    }
    throw new Error("不支持该窗口动作");
  });
}

async function openActionWindow(
  url: string,
  getMainWindow: () => BrowserWindow | null,
  showHeaderBar: boolean,
  title?: string,
): Promise<boolean> {
  const host=getMainWindow();
  const actionTrusted=!!host&&!host.isDestroyed()&&(isTrustedActionDocument(url)||isTrustedActionDocument(url,await readTrustedActionOrigins()));
  if(host?.isDestroyed())throw new Error("宿主窗口不可用");
  const win = new BrowserWindow({
    width: 1120,
    height: 760,
    minWidth: 720,
    minHeight: 520,
    title: title?.trim() || "PisaMusic",
    frame: showHeaderBar,
    show: false,
    autoHideMenuBar: true,
    parent: host ?? undefined,
    webPreferences: {
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      partition: "pisa-action-window",
      ...(actionTrusted?{preload:resolveActionOnlyPreloadPath()}:{}),
    },
  });
  if(actionTrusted&&host)registerStandaloneActionWindow(host,win);
  win.webContents.session.setPermissionCheckHandler(() => false);
  win.webContents.session.setPermissionRequestHandler((_contents, _permission, resolve) => resolve(false));
  win.webContents.setWindowOpenHandler(({ url: targetUrl }) => {
    const safeUrl = normalizeActionWebUrl(targetUrl);
    if (safeUrl) void shell.openExternal(safeUrl).catch(() => undefined);
    return { action: "deny" };
  });
  win.webContents.on("will-navigate", (event) => {
    if (!normalizeActionWebUrl(event.url)) event.preventDefault();
  });
  win.webContents.on("will-redirect", (event) => {
    if (!normalizeActionWebUrl(event.url)) event.preventDefault();
  });
  if (!showHeaderBar) {
    win.webContents.on("before-input-event", (event, input) => {
      if (input.type === "keyDown" && input.key === "Escape") {
        event.preventDefault();
        win.close();
      }
    });
  }
  try {
    await win.loadURL(url);
    win.show();
    return true;
  } catch (error) {
    if (!win.isDestroyed()) win.destroy();
    throw error;
  }
}

function normalizeHttpUrl(raw?: string) {
  if (!raw) return "";
  try {
    const url = new URL(raw.trim());
    if (url.protocol !== "http:" && url.protocol !== "https:") return "";
    return url.toString();
  } catch {
    return "";
  }
}

function normalizeActionWebUrl(raw?: string) {
  if (!raw || !/^https?:\/\/[^/?#]+/i.test(raw) || /[\\\u0000-\u0020\u007f]/.test(raw) || /^https?:\/\/[^/?#]*@/i.test(raw)) return "";
  const url = normalizeHttpUrl(raw);
  if (!url) return "";
  const parsed = new URL(url);
  return parsed.username || parsed.password ? "" : url;
}
