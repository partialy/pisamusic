import { isProtectedDefaultAvatar } from "./defaultAccountAvatarService";
import { deletePlaylistCoverFile } from "./playlistCoverCleanup";
import { deleteFaqImageFile } from "./faqImageService";
import { readUserById } from "../db/userStore";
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

type DeleteObject = (bucket: string, key: string) => Promise<void>;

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

export async function deleteManagedFileRecord(id: string): Promise<FileRecordInfo> {
  const file = (await readFileRecordById(id));
  if (!file) throw new Error("文件记录不存在");

  if (file.usageType === "player-theme") throw new Error("主题版本资源须通过播放器主题管理，不可直接删除");
  if (file.usageType === "faq-image") return deleteFaqImageFile(id);
  if (file.usageType === "playlist-cover") return deletePlaylistCoverFile(id);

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
  if (file.usageType === "account-avatar" && file.ownerUserId && (await readUserById(file.ownerUserId))?.avatarKey === file.objectKey) {
    throw new Error("当前账号头像仍被引用，请先更换头像");
  }
  if (file.usageType === "feedback-image" && file.referencedBy.length > 0) throw new Error("图片仍被反馈引用，请从反馈管理删除");
  if (file.usageType === "announcement-image" && file.referencedBy.length > 0) {
    throw new Error("公告图片仍被公告内容引用，不能直接删除");
  }

  if (file.usageType === "cloud-music") {
    const track = (await readCloudMusicByFileRecordId(id));
    if (track) {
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
