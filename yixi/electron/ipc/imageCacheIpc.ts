import { ipcMain } from "electron";
import {
  clearImageCache,
  evictCachedImage,
  getImageCacheSnapshot,
  getOrFetchImage,
  isImageCached,
  readCachedImage,
} from "../imageCache";

let registered = false;

export function setupImageCacheIpc(): void {
  if (registered) return;
  registered = true;

  ipcMain.handle("image-cache:status", () => getImageCacheSnapshot());

  ipcMain.handle("image-cache:is-cached", (_event, url: unknown) => {
    if (typeof url !== "string") return false;
    return isImageCached(url);
  });

  ipcMain.handle("image-cache:read", async (_event, url: unknown) => {
    if (typeof url !== "string") return null;
    const record = await readCachedImage(url);
    if (!record) return null;
    return {
      bytes: new Uint8Array(record.bytes),
      contentType: record.contentType,
    };
  });

  ipcMain.handle("image-cache:fetch", async (_event, url: unknown, forceRefresh?: unknown) => {
    if (typeof url !== "string") return null;
    const record = await getOrFetchImage(url, { forceRefresh: Boolean(forceRefresh) });
    if (!record) return null;
    return {
      bytes: new Uint8Array(record.bytes),
      contentType: record.contentType,
    };
  });

  ipcMain.handle("image-cache:evict", (_event, url: unknown) => {
    if (typeof url !== "string") return false;
    return evictCachedImage(url);
  });

  ipcMain.handle("image-cache:clear", async () => {
    await clearImageCache();
    return getImageCacheSnapshot();
  });
}
