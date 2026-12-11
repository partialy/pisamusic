import { publicRequestCache, publicCacheTtl, type Operation } from "../requestCache/cacheManager";
import { ipcMain, BrowserWindow } from "electron";
import {
  clearMediaCache,
  getMediaCacheStatus,
  listMediaCacheSongs,
  refreshMediaCachePolicy,
} from "../mediaCache";

let registered = false;

export function setupMediaCacheIpc() {
  if (registered) return;
  registered = true;
  let lastStaleNotice = 0;
  publicRequestCache.onStaleHit = operation => {
    if (operation === "lyrics" || operation === "metadata") return;
    const win = BrowserWindow.getFocusedWindow();
    if (!win || win.isDestroyed() || Date.now() - lastStaleNotice < 30000) return;
    lastStaleNotice = Date.now();
    win.webContents.send("request-cache:stale");
  };
  ipcMain.handle("request-cache:status", () => publicRequestCache.status());
  ipcMain.handle("request-cache:clear", (_event, operation?: unknown) => {
    if (operation !== undefined && (typeof operation !== "string" || !Object.hasOwn(publicCacheTtl, operation))) throw new Error("Invalid cache category");
    publicRequestCache.clear(operation as Operation | undefined);
    return publicRequestCache.status();
  });
  ipcMain.handle("request-cache:enabled", (_event, enabled: unknown) => {
    if (typeof enabled !== "boolean") throw new Error("Invalid cache setting");
    return publicRequestCache.setEnabled(enabled);
  });
  ipcMain.handle("media-cache:status", () => getMediaCacheStatus());
  ipcMain.handle("media-cache:list", (_event,keyword:string,offset:number,limit:number)=>listMediaCacheSongs(keyword,offset,limit));
  ipcMain.handle("media-cache:refresh-policy", () => refreshMediaCachePolicy());
  ipcMain.handle("media-cache:clear", () => clearMediaCache());
}
