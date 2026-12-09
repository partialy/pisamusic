import { ipcMain, session, type BrowserWindow, type WebContents } from "electron";
import discoverHtml from "../../../pm/app/src/main/assets/discover/index.html?raw";
import {
  createDefaultDiscoverNativeLayout,
  normalizeDiscoverNativeLayout,
  type DiscoverNativeLayout,
} from "../../src/types/discoverNative";
import { requestSystem, unwrapResponse } from "../system/systemClient";
import { prepareWebHostUrl, registerTrustedH5OriginFromUrl, registerTrustedH5OriginsFromDiscoverLayout } from "../webHost/webHostService";

export const DISCOVER_PARTITION = "pisa-discover";
const LOCAL_DISCOVER_URL = `data:text/html;charset=utf-8,${encodeURIComponent(discoverHtml)}`;
const approvedSources = new WeakMap<WebContents, string>();
const requests = new WeakMap<WebContents, AbortController>();
let cachedDiscoverNativeLayout: DiscoverNativeLayout | null = null;

function normalizeWebUrl(raw: string): string | null {
  try {
    const url = new URL(raw);
    return (url.protocol === "https:" || url.protocol === "http:") && !url.username && !url.password
      ? url.href
      : null;
  } catch {
    return null;
  }
}

export function setupDiscoverIpc(getMainWindow: () => BrowserWindow | null) {
  ipcMain.handle("discover:get-layout", async (event) => {
    if (event.sender !== getMainWindow()?.webContents || event.senderFrame !== event.sender.mainFrame) {
      throw new Error("发现页配置只能从主窗口读取");
    }
    try {
      const data = unwrapResponse(
        await requestSystem<{ url?: string; updatedAt?: number; nativeLayout?: unknown }>(
          "/api/config/discover",
          {
            token: null,
            encrypted: false,
            signal: AbortSignal.timeout(10_000),
            recordFailure: false,
          },
        ),
      );
      if (data?.nativeLayout) {
        const normalized = normalizeDiscoverNativeLayout(data.nativeLayout);
        registerTrustedH5OriginsFromDiscoverLayout(normalized);
        cachedDiscoverNativeLayout = normalized;
        return normalized;
      }
    } catch {
      // 网络失败时回退内存缓存或默认骨架
    }
    return cachedDiscoverNativeLayout ?? createDefaultDiscoverNativeLayout();
  });

  ipcMain.handle("discover:get-page", async (event) => {
    if (event.sender !== getMainWindow()?.webContents || event.senderFrame !== event.sender.mainFrame) {
      throw new Error("发现页只能从主窗口打开");
    }

    const host = event.sender;
    requests.get(host)?.abort();
    approvedSources.delete(host);
    const request = new AbortController();
    requests.set(host, request);
    try {
      const { url, businessH5 } = unwrapResponse(await requestSystem<{ url: string; businessH5?: boolean }>("/api/config/discover", {
        token: null,
        encrypted: false,
        signal: AbortSignal.any([request.signal, AbortSignal.timeout(10_000)]),
      }));
      if (request.signal.aborted || host.isDestroyed()) throw new Error("发现页加载已取消");
      if (typeof url !== "string") throw new Error("发现页网址无效");
      const source = url.trim() === "USE_LOCAL_FILE" ? LOCAL_DISCOVER_URL : normalizeWebUrl(url);
      if (!source) throw new Error("发现页网址无效");
      if (businessH5 === true && url.trim() !== "USE_LOCAL_FILE") {
        registerTrustedH5OriginFromUrl(source);
        const prepared = await prepareWebHostUrl(host, source);
        if(request.signal.aborted || host.isDestroyed())throw new Error("Discover request cancelled");
        if (prepared.trustedHost) return prepared;
      }
      approvedSources.set(host, source);
      return { url: source, trustedHost: false };
    } finally {
      if (requests.get(host) === request) requests.delete(host);
    }
  });
}

export function initDiscoverGuestSession() {
  const guestSession = session.fromPartition(DISCOVER_PARTITION);
  guestSession.setPermissionCheckHandler(() => false);
  guestSession.setPermissionRequestHandler((_contents, _permission, resolve) => resolve(false));
}

export function tryAttachDiscoverWebview(
  host: WebContents,
  event: Electron.Event,
  preferences: Electron.WebPreferences,
  params: Record<string, string>,
): boolean {
  if (params.partition !== DISCOVER_PARTITION) return false;
  const approvedSource = approvedSources.get(host);
  if (!approvedSource || approvedSource !== params.src) {
    event.preventDefault();
    return true;
  }
  approvedSources.delete(host);
  delete preferences.preload;
  Object.assign(preferences, {
    nodeIntegration: false,
    nodeIntegrationInWorker: false,
    nodeIntegrationInSubFrames: false,
    contextIsolation: true,
    sandbox: true,
    webSecurity: true,
    allowRunningInsecureContent: false,
    webviewTag: false,
    devTools: false,
  });
  return true;
}

export function tryHandleDiscoverDidAttach(guest: WebContents): boolean {
  if (guest.session !== session.fromPartition(DISCOVER_PARTITION)) return false;
  guest.setWindowOpenHandler(() => ({ action: "deny" }));
  guest.on("will-navigate", (event) => {
    if (!normalizeWebUrl(event.url)) event.preventDefault();
  });
  guest.on("will-redirect", (event) => {
    if (!normalizeWebUrl(event.url)) event.preventDefault();
  });
  return true;
}
