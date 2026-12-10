import { dialog, ipcMain } from "electron";
import { mkdir, unlink, writeFile } from "fs/promises";
import { randomUUID } from "node:crypto";
import { compressImage, readImageSource, imagePolicies } from "../images/imageCompression";
import path from "path";
import { getAppDataPath } from "../core/appPaths";
import { identityRevision } from "../account/accountIdentity";

import { selectManagedPlaylistCover } from "../playlistCover/coverAssets";

let registered = false;

async function saveBackground(data: Buffer) {
  const encoded = await compressImage(data, imagePolicies.background);
  const bgDir = getAppDataPath("backgrounds");
  await mkdir(bgDir, { recursive: true });
  const targetPath = path.join(bgDir, "bg-" + randomUUID() + ".webp");
  await writeFile(targetPath, encoded, { flag: "wx" });
  return { targetPath, url: "file:///" + targetPath.replace(/\\/g, "/") };
}

export function setupDialogIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle("dialog:select-directory", async (_event, title?: string) => {
    const result = await dialog.showOpenDialog({
      title,
      properties: ["openDirectory"],
    });
    if (result.canceled || !result.filePaths.length) return null;
    return result.filePaths[0] ?? null;
  });

  ipcMain.handle("dialog:select-playlist-cover", selectManagedPlaylistCover);
  ipcMain.handle("image:compress-cover", async (_event, data: ArrayBuffer) => {
    const revision = identityRevision();
    if (!(data instanceof ArrayBuffer)) throw new Error("图片数据无效");
    const bytes = await compressImage(Buffer.from(data), imagePolicies.cover);
    if (identityRevision() !== revision) throw new Error("账号操作已过期");
    return new Uint8Array(bytes).buffer;
  });

  ipcMain.handle("image:import-background", async (_event, data: ArrayBuffer) => {
    if (!(data instanceof ArrayBuffer)) throw new Error("图片数据无效");
    return (await saveBackground(Buffer.from(data))).url;
  });

  ipcMain.handle("dialog:select-background-image", async () => {
    const result = await dialog.showOpenDialog({
      title: "选择背景图片",
      properties: ["openFile"],
      filters: [
        {
          name: "Images",
          extensions: ["jpg", "jpeg", "png", "webp", "gif"],
        },
      ],
    });
    if (result.canceled || !result.filePaths.length) return null;

    return (await saveBackground(await readImageSource(result.filePaths[0]))).url;
  });

  ipcMain.handle("dialog:select-background-images", async () => {
    const result = await dialog.showOpenDialog({
      title: "选择背景图片（支持多选）",
      properties: ["openFile", "multiSelections"],
      filters: [
        {
          name: "Images",
          extensions: ["jpg", "jpeg", "png", "webp", "gif"],
        },
      ],
    });
    if (result.canceled || !result.filePaths.length) return [];

    const results: Awaited<ReturnType<typeof saveBackground>>[] = [];
    try {
      for (const sourcePath of result.filePaths) {
        results.push(await saveBackground(await readImageSource(sourcePath)));
      }
      return results.map(item => item.url);
    } catch (error) {
      await Promise.allSettled(results.map(item => unlink(item.targetPath)));
      throw error;
    }
  });

  ipcMain.handle("dialog:delete-background-image", async (_event, fileUrl: string) => {
    if (typeof fileUrl !== "string" || !fileUrl) return false;
    try {
      const cleanPath = fileUrl.replace(/^file:\/\/\/?/, "").replace(/\//g, "\\");
      const bgDir = getAppDataPath("backgrounds");
      const resolvedTarget = path.resolve(cleanPath);
      const resolvedBgDir = path.resolve(bgDir);
      if (!resolvedTarget.startsWith(resolvedBgDir)) return false;
      await unlink(resolvedTarget);
      return true;
    } catch {
      return false;
    }
  });
}
