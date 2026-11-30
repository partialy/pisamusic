import "./actionPreload";
import { contextBridge, ipcRenderer } from "electron";

// Standalone windows expose the action channel only; legacy data methods remain in webview hosts.
if (process.isMainFrame && ipcRenderer.sendSync("webhost:legacy-preload-allowed") === true) contextBridge.exposeInMainWorld("PisaDesktopHost", {
  verifyHostAccess: (nonce: string) =>
    String(ipcRenderer.sendSync("webhost:verify-host-access", String(nonce ?? "")) ?? ""),
  isDarkMode: () => Boolean(ipcRenderer.sendSync("webhost:is-dark-mode")),
  getHostTheme: () => ipcRenderer.sendSync("webhost:get-theme"),
  hasHeaderBar: () => false,
  getSafeAreaInsets: () => JSON.stringify({ statusBarHeight: 0, navigationBarHeight: 0 }),
  setTitle: (title: string) => ipcRenderer.send("webhost:set-title", String(title ?? "")),
  close: () => ipcRenderer.send("webhost:close"),
  navigateBack: () => ipcRenderer.send("webhost:navigate-back"),
  getUserProfile: () => ipcRenderer.invoke("webhost:get-user-profile"),
  fetchDownloadQuota: () => ipcRenderer.invoke("webhost:fetch-download-quota"),
  requestSystemApi: (_callbackId: string, method: string, path: string, bodyJson?: string) =>
    ipcRenderer.invoke("webhost:request-system-api", {
      method: String(method ?? ""),
      path: String(path ?? ""),
      bodyJson: typeof bodyJson === "string" ? bodyJson : undefined,
    }),
});
