import { isProtectedDefaultAvatar } from "./defaultAccountAvatarService";
import { deletePlaylistCoverFile } from "./playlistCoverCleanup";
import { deleteFaqImageFile } from "./faqImageService";
import { readAppShareConfig } from "../db/appShareStore";
import { deletingAppShareIcons } from "./appShareIconLifecycle";
import { deletingDiscoverImages } from "./discoverImageService";
import { deletingSidebarMenuIcons } from "./sidebarMenuService";
import { readCloudMusicByFileRecordId } from "../db/cloudMusicStore";
import {
  completeUpdateHistoryDeletion,
  deleteFileRecordAndCleanupReferences,
  prepareUpdateHistoryDeletion,
  readFileRecordById,
  readReleaseFileById,
  readReleaseFileForHistory,
  type FileRecordInfo,
  type ReleaseFileInfo,
  type UpdateHistoryDeletionPlan,
} from "../db/configStore";
import { deleteCloudMusic } from "./cloudMusicService";
import { deleteStorageObject } from "./storage/objectStorage";
import { getAppDb } from "../db/appDb";
import { findFileRecordDeleteBlockers, listFileRecords, type FileRecordListQuery } from "../db/files/fileRecordStore";
import { hasActiveFileMigration } from "../db/files/fileMigrationStore";
import { coverResourceForFile } from "../db/playlistCoverCleanupStore";
import { COVER_GRACE_MS } from "../db/playlistCoverStore";
import { fileAvatarOwnerId } from "../db/files/fileImageReferences";

type DeleteObject = (bucket: string, key: string) => Promise<void>;

export async function listAdminFileRecords(query: FileRecordListQuery) {
  const result = await listFileRecords(query);
  const ids = [...new Set(result.list.flatMap(file => {
    const id = file.usageType === "account-avatar" ? fileAvatarOwnerId(file) : undefined;
    return id ? [id] : [];
  }))];
  const owners = ids.length ? await getAppDb().query<{ id: string; display_name: string; username: string; avatar_key: string }>(
    `SELECT id,display_name,username,avatar_key FROM users WHERE id IN (${ids.map(() => "?").join(",")})`, ids) : [];
  const byId = new Map(owners.map(owner => [owner.id, owner]));
  return { ...result, list: result.list.map(file => {
    if (file.usageType !== "account-avatar") return file;
    const owner = byId.get(fileAvatarOwnerId(file) ?? "");
    if (owner && (file.ownerUserId || owner.avatar_key === file.objectKey)) return { ...file, avatarOwner: {
      id: owner.id, name: owner.display_name || owner.username, current: owner.avatar_key === file.objectKey,
    } };
    return { ...file, avatarOwner: null, defaultAvatar: isProtectedDefaultAvatar(file.id) };
  }) };
}

function isCompressionBackup(file: FileRecordInfo): boolean {
  return typeof file.ownerSnapshot.compressionReplacedBy === "string" &&
    Number.isSafeInteger(file.ownerSnapshot.compressionReplacedAt);
}

function isCompressionBackupProtected(file: FileRecordInfo): boolean {
  return isCompressionBackup(file) && Date.now() - Number(file.ownerSnapshot.compressionReplacedAt) < COVER_GRACE_MS;
}

async function isAvatarInUse(file: FileRecordInfo) {
  const db = getAppDb();
  const owner = fileAvatarOwnerId(file);
  const match = "avatar_key=? OR avatar=?";
  const references = [file.objectKey, "/uploads/account-avatars/managed/" + file.id];
  return Boolean(await (owner
    ? db.queryOne(`SELECT id FROM users WHERE id=? AND (${match})`, [owner, ...references])
    : db.queryOne(`SELECT id FROM users WHERE ${match} LIMIT 1`, references)));
}

const maxBatchFiles = 40;
export class FileBatchInputError extends Error {}
class FileBatchBlockedError extends Error {}
function batchIds(input: unknown) {
  const ids = (input as { ids?: unknown } | null)?.ids;
  if (!Array.isArray(ids) || !ids.length || ids.length > maxBatchFiles ||
      !ids.every(id => typeof id === "string" && id.length <= 191 && id.trim() === id && id.length > 0)) {
    throw new FileBatchInputError(`请选择 1 到 ${maxBatchFiles} 个有效文件`);
  }
  return [...new Set<string>(ids)];
}

async function batchDeleteBlocker(file: FileRecordInfo): Promise<string | null> {
  const db = getAppDb();
  if (file.status === "pending") return "待上传或正在回收的文件请单独处理";
  if (await hasActiveFileMigration(db, file.id)) return "文件正在迁移";
  if (isCompressionBackupProtected(file)) return "原图仍在压缩替换后的保留期";
  const release = await findFileRecordDeleteBlockers(file.id);
  if (release.length) return release.join("、") + "仍在使用";
  if (file.usageType === "player-theme") return "请在播放器主题管理中处理";
  if (file.usageType === "cloud-music" &&
      await db.queryOne("SELECT id FROM cloud_music_assets WHERE file_record_id=?", [file.id])) return "该文件关联曲目，请在网盘音乐中处理";
  if (file.usageType === "account-avatar") {
    if (isProtectedDefaultAvatar(file.id)) return "当前系统默认头像仍在使用";
    if (await isAvatarInUse(file)) return "当前用户头像仍在使用";
  }
  if (file.usageType === "app-share-icon" && (await readAppShareConfig()).iconFileId === file.id) return "当前 App 分享图标仍在使用";
  if (file.usageType === "playlist-cover" && !isCompressionBackup(file) &&
      (file.referencedBy.length || Date.now() - Number(file.createdAt) < COVER_GRACE_MS)) {
    return "歌单封面仍被引用或尚在回收保护期";
  }
  if (["sidebar-menu-icon", "discover-image", "faq-image", "feedback-image", "feedback-reply-image", "announcement-image"].includes(file.usageType) &&
      file.referencedBy.length) return "文件仍被引用";
  return null;
}

export type FileBatchDeleteItem = { id: string; fileName: string; fileSize: number;
  status: "ready" | "blocked" | "missing" | "already-deleted" | "deleted" | "pending" | "failed"; reason?: string };

export async function previewFileBatchDeletion(input: unknown): Promise<FileBatchDeleteItem[]> {
  return Promise.all(batchIds(input).map(async id => {
    const file = await readFileRecordById(id);
    if (!file) return { id, fileName: id, fileSize: 0, status: "missing", reason: "文件记录不存在" };
    const item = { id, fileName: file.fileName, fileSize: file.fileSize };
    if (file.status === "deleted") return { ...item, status: "already-deleted" };
    const reason = await batchDeleteBlocker(file);
    return reason ? { ...item, status: "blocked", reason } : { ...item, status: "ready" };
  }));
}

export async function executeFileBatchDeletion(input: unknown): Promise<FileBatchDeleteItem[]> {
  if ((input as { confirm?: unknown } | null)?.confirm !== true) throw new FileBatchInputError("请先确认批量删除");
  const items = await previewFileBatchDeletion(input);
  const results: FileBatchDeleteItem[] = [];
  for (const item of items) {
    if (item.status !== "ready") { results.push(item); continue; }
    try {
      const current = await readFileRecordById(item.id);
      if (!current || current.status === "deleted") {
        results.push({ ...item, status: current ? "already-deleted" : "missing" });
        continue;
      }
      const deleted = await deleteManagedFileRecord(item.id, { batch: true });
      results.push({ ...item, status: deleted.status === "pending" ? "pending" : "deleted" });
    } catch (error) {
      results.push({ ...item, status: error instanceof FileBatchBlockedError ? "blocked" : "failed",
        reason: error instanceof Error ? error.message : "删除失败" });
    }
  }
  return results;
}

export type DeletedUpdateHistory = {
  id: string;
  deletedFiles: FileRecordInfo[];
};

export async function previewManagedUpdateHistoryDeletion(historyId: string): Promise<UpdateHistoryDeletionPlan> {
  const prepared = (await prepareUpdateHistoryDeletion(historyId));
  if (!prepared.ok) {
    if (prepared.reason === "NOT_FOUND") throw new Error("发布记录不存在");
    throw new Error("当前最新版本不可删除");
  }
  return prepared.plan;
}

export async function deleteManagedFileRecord(id: string, options?: { batch: boolean }): Promise<FileRecordInfo> {
  const file = (await readFileRecordById(id));
  if (!file) throw new Error("文件记录不存在");
  if (options?.batch) {
    if (file.status === "deleted") return file;
    const blocker = await batchDeleteBlocker(file);
    if (blocker) throw new FileBatchBlockedError(blocker);
  }

  if (file.usageType === "player-theme") throw new Error("主题版本资源须通过播放器主题管理，不可直接删除");
  if (file.usageType === "faq-image") return deleteFaqImageFile(id);
  if (isCompressionBackupProtected(file)) throw new Error("原图仍在压缩替换后的保留期");
  if (file.usageType === "playlist-cover" &&
      (!isCompressionBackup(file) || await coverResourceForFile(id))) return deletePlaylistCoverFile(id);

  if (file.usageType === "app-share-icon") {
    if ((await readAppShareConfig()).iconFileId === id) throw new Error("当前 App 分享图标不能删除，请先更换图标");
    if (deletingAppShareIcons.has(id)) throw new Error("图标正在删除，请稍后重试");
    deletingAppShareIcons.add(id);
    try {
      if (file.status !== "deleted") await deleteStorageObject(file);
      return (await deleteFileRecordAndCleanupReferences(id));
    } finally { deletingAppShareIcons.delete(id); }
  }
  if (file.usageType === "sidebar-menu-icon") {
    if (file.referencedBy.length > 0) throw new Error("侧栏菜单图标仍被菜单项引用，不能直接删除");
    if (deletingSidebarMenuIcons.has(id)) throw new Error("图标正在删除，请稍后重试");
    deletingSidebarMenuIcons.add(id);
    try {
      if (file.status !== "deleted") await deleteStorageObject(file);
      return await deleteFileRecordAndCleanupReferences(id);
    } finally {
      deletingSidebarMenuIcons.delete(id);
    }
  }
  if (file.usageType === "discover-image") {
    if (file.referencedBy.length > 0) throw new Error("发现页图片仍被发现页配置引用，不能直接删除");
    if (deletingDiscoverImages.has(id)) throw new Error("图片正在删除，请稍后重试");
    deletingDiscoverImages.add(id);
    try {
      if (file.status !== "deleted") await deleteStorageObject(file);
      return await deleteFileRecordAndCleanupReferences(id);
    } finally {
      deletingDiscoverImages.delete(id);
    }
  }
  if (file.usageType === "account-avatar" && file.ownerType === "system" && isProtectedDefaultAvatar(id)) {
    throw new Error("当前默认头像仍被引用，请先更换头像");
  }
  if (file.usageType === "account-avatar" && await isAvatarInUse(file)) {
    throw new Error("当前账号头像仍被引用，请先更换头像");
  }
  if (file.usageType === "feedback-image" && file.referencedBy.length > 0) throw new Error("图片仍被反馈引用，请从反馈管理删除");
  if (file.usageType === "announcement-image" && file.referencedBy.length > 0) {
    throw new Error("公告图片仍被公告内容引用，不能直接删除");
  }

  if (file.usageType === "cloud-music") {
    const track = (await readCloudMusicByFileRecordId(id));
    if (track) {
      if (options?.batch) throw new FileBatchBlockedError("该文件关联曲目，请在网盘音乐中处理");
      await deleteCloudMusic(track.uuid);
      const deleted = (await readFileRecordById(id));
      if (!deleted) throw new Error("网盘音乐文件记录删除失败");
      return deleted;
    }
  }

  if (file.status !== "deleted") {
    await deleteStorageObject(file);
  }

  return (await deleteFileRecordAndCleanupReferences(id));
}

export async function deleteManagedReleaseFileForHistory(historyId: string): Promise<ReleaseFileInfo> {
  const file = (await readReleaseFileForHistory(historyId));
  if (!file) throw new Error("该发布记录没有可删除的安装包");

  await deleteManagedFileRecord(file.id);

  const deleted = (await readReleaseFileById(file.id));
  if (!deleted) throw new Error("安装包文件状态更新失败");
  return { ...deleted, historyId };
}

export async function deleteManagedUpdateHistory(
  historyId: string,
  deleteObject?: DeleteObject,
): Promise<DeletedUpdateHistory> {
  const plan = (await previewManagedUpdateHistoryDeletion(historyId));

  for (const file of plan.files) {
    if (deleteObject) await deleteObject(file.bucket, file.objectKey);
    else await deleteStorageObject(file);
  }

  return {
    id: historyId,
    deletedFiles: (await completeUpdateHistoryDeletion(
      historyId,
      plan.files.map((file) => file.id),
    )),
  };
}
