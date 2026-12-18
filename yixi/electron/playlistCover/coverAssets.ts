import { dialog } from "electron";
import { compressImage, readImageSource, imagePolicies } from "../images/imageCompression";
import { randomUUID } from "node:crypto";
import { mkdir, writeFile } from "node:fs/promises";
import { readFileSync } from "node:fs";
import path from "node:path";
import { getAppDataPath } from "../core/appPaths";
import { getAppDatabase } from "../database";
import { captureAccountLibrary, isCurrentLibrary } from "../account/accountLibraryContext";
import type { PlaylistCoverSelection } from "../../src/types/playlistCover";
const ASSETS_KEY = "main/private/playlist-cover-assets";
type Asset = { userId: string; createdAt: number; importedOwners?: string[] };
const validId = (value: string) => /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value);
export function coverAssetPath(assetId: string, userId: string) {
  const assets = getAppDatabase().getSetting<Record<string, Asset>>(ASSETS_KEY)?.value ?? {};
  if (!validId(assetId) || !(assets[assetId]?.userId === userId || assets[assetId]?.importedOwners?.includes(userId))) throw new Error("本机封面不可用，请重新选择");
  return path.join(getAppDataPath("covers", "playlists"), `${assetId}.jpg`);
}
export function coverAssetPreview(assetId: string, userId: string) {
  try { return `data:image/jpeg;base64,${readFileSync(coverAssetPath(assetId, userId)).toString("base64")}`; }
  catch { return ""; }
}
async function saveCompressedPlaylistCover(
  context: ReturnType<typeof captureAccountLibrary>,
  sourceBuffer: Buffer,
): Promise<PlaylistCoverSelection> {
  const encoded = await compressImage(sourceBuffer, imagePolicies.playlist);
  if (!isCurrentLibrary(context)) throw new Error("账号已变化，请重新选择");
  const assetId = randomUUID();
  await mkdir(getAppDataPath("covers", "playlists"), { recursive: true });
  await writeFile(path.join(getAppDataPath("covers", "playlists"), `${assetId}.jpg`), encoded, { flag: "wx" });
  if (!isCurrentLibrary(context)) throw new Error("账号已变化，请重新选择");
  const assets = getAppDatabase().getSetting<Record<string, Asset>>(ASSETS_KEY)?.value ?? {};
  assets[assetId] = { userId: context.scope.accountId, createdAt: Date.now() };
  getAppDatabase().setSetting(ASSETS_KEY, assets);
  return { assetId, preview: `data:image/jpeg;base64,${encoded.toString("base64")}` };
}

export async function selectManagedPlaylistCover(): Promise<PlaylistCoverSelection | null> {
  const context = captureAccountLibrary();
  const result = await dialog.showOpenDialog({ title: "选择歌单封面", properties: ["openFile"], filters: [{ name: "JPG / PNG / WebP（原图最大 32MiB）", extensions: ["jpg", "jpeg", "png", "webp"] }] });
  if (!isCurrentLibrary(context)) throw new Error("账号已变化，请重新选择");
  if (result.canceled || !result.filePaths.length) return null;
  return saveCompressedPlaylistCover(context, await readImageSource(result.filePaths[0]));
}

export async function importManagedPlaylistCover(data: ArrayBuffer): Promise<PlaylistCoverSelection> {
  if (!(data instanceof ArrayBuffer) || data.byteLength <= 0) throw new Error("封面图片数据无效");
  const context = captureAccountLibrary();
  return saveCompressedPlaylistCover(context, Buffer.from(data));
}

/** 只能由 main 明确确认导入调用；共享受管副本，不更改未关联原件的归属。 */
export function authorizeImportedCoverAsset(assetId: string, targetUserId: string) {
  coverAssetPath(assetId, "");
  const assets = getAppDatabase().getSetting<Record<string, Asset>>(ASSETS_KEY)?.value ?? {};
  const asset = assets[assetId];
  asset.importedOwners = [...new Set([...(asset.importedOwners ?? []), targetUserId])];
  getAppDatabase().setSetting(ASSETS_KEY, assets);
}
