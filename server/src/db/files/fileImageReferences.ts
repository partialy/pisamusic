import type { DbTransaction } from "../core/types";
import { bumpCloudMusicCacheRevision } from "../cloudMusicCacheRevision";
import { allocateVersions, findItems, insertItems, insertLogs, type SyncChange } from "../syncStore";
import type { FileRecordInfo } from "./fileRecordStore";

export type ImageReference = { kind: "avatar"; userId: string } |
  { kind: "playlist"; userId: string; resourceId: string } |
  { kind: "cloud"; assetId: string; trackId: string };

const imageExtension = /\.(?:avif|bmp|cur|gif|heic|heif|ico|jpe?g|jxl|jp2|png|svg|tiff?|webp)$/i;

export function isStoredImage(file: Pick<FileRecordInfo, "mimeType" | "fileName">) {
  const mime = file.mimeType.toLowerCase();
  return mime.startsWith("image/") || ((!mime || mime === "application/octet-stream") && imageExtension.test(file.fileName));
}

export function isImageCompressionBackup(file: FileRecordInfo): boolean {
  return typeof file.ownerSnapshot.compressionReplacedBy === "string" &&
    Number.isSafeInteger(file.ownerSnapshot.compressionReplacedAt);
}

export async function switchCompressedImage(tx: DbTransaction, oldFile: FileRecordInfo,
  image: Pick<FileRecordInfo, "provider" | "bucket" | "objectKey" | "hash" | "fileName" | "mimeType" | "fileSize">,
  backupId: string, now: number) {
  const changed = await tx.execute(
    `UPDATE file_records SET provider=?,bucket=?,object_key=?,hash=?,file_name=?,mime_type=?,file_size=?
     WHERE id=? AND status='uploaded' AND deleted_at IS NULL`,
    [image.provider, image.bucket, image.objectKey, image.hash, image.fileName, image.mimeType, image.fileSize, oldFile.id]);
  if (!changed.affectedRows) throw new Error("原图已变化，请重新压缩");
  await tx.execute(
    `INSERT INTO file_records (id,usage_type,owner_type,owner_user_id,owner_snapshot_json,platform,version,asset_type,
      provider,bucket,object_key,hash,file_name,mime_type,file_size,download_url,status,referenced_by,created_at)
     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'','uploaded','[]',?)`,
    [backupId, oldFile.usageType, oldFile.ownerType, oldFile.ownerUserId, JSON.stringify({
      compressionReplacedBy: oldFile.id, compressionReplacedAt: now,
    }), oldFile.platform, oldFile.version, oldFile.assetType, oldFile.provider, oldFile.bucket, oldFile.objectKey,
    oldFile.hash, oldFile.fileName, oldFile.mimeType, oldFile.fileSize, now]);
}

export function fileAvatarOwnerId(file: FileRecordInfo): string | undefined {
  return file.ownerUserId ?? /^pisamusic\/account-avatars\/([^/]+)\//.exec(file.objectKey)?.[1];
}

export async function findImageReference(tx: DbTransaction, file: FileRecordInfo): Promise<ImageReference | null> {
  if (file.usageType === "account-avatar") {
    const userId = fileAvatarOwnerId(file);
    if (!userId) return null;
    const user = await tx.queryOne("SELECT id FROM users WHERE id=? AND avatar_key=?", [userId, file.objectKey]);
    return user ? { kind: "avatar", userId } : null;
  }
  if (file.usageType === "playlist-cover" && file.ownerUserId) {
    const cover = await tx.queryOne<{ id: string }>(
      "SELECT id FROM playlist_cover_resources WHERE file_record_id=? AND owner_user_id=? AND state='ready'",
      [file.id, file.ownerUserId]);
    return cover ? { kind: "playlist", userId: file.ownerUserId, resourceId: cover.id } : null;
  }
  if (file.usageType === "cloud-music") {
    const asset = await tx.queryOne<{ id: string; track_uuid: string }>(
      `SELECT a.id,a.track_uuid FROM cloud_music_assets a JOIN cloud_music_tracks t ON t.uuid=a.track_uuid
       WHERE a.file_record_id=? AND a.kind IN ('cover-uploaded','cover-extracted')
       AND a.state='uploaded' AND a.is_current=1 AND a.deleted_at IS NULL AND t.deleted_at IS NULL
       AND NOT EXISTS (SELECT 1 FROM cloud_music_deletions d WHERE d.uuid=t.uuid)`, [file.id]);
    return asset ? { kind: "cloud", assetId: asset.id, trackId: asset.track_uuid } : null;
  }
  return null;
}

async function updatePlaylistCoverSync(tx: DbTransaction, target: Extract<ImageReference, { kind: "playlist" }>,
  newFile: FileRecordInfo, url: string, now: number) {
  const refs = await tx.query<{ user_id: string; playlist_id: string }>(
    "SELECT user_id,playlist_id FROM playlist_cover_refs WHERE resource_id=? ORDER BY playlist_id", [target.resourceId]);
  if (!refs.length) return;
  if (refs.some(ref => ref.user_id !== target.userId)) throw new Error("歌单封面归属不一致");
  const rows = await findItems(tx, target.userId, refs.map(ref => ({ itemType: "user_playlist", itemKey: ref.playlist_id })));
  if (rows.length !== refs.length) throw new Error("歌单封面同步数据已变化");
  const payloads = rows.map(row => {
    const payload = JSON.parse(row.payload_json) as { coverResource?: { resourceId?: string } } | null;
    if (Number(row.deleted) || payload?.coverResource?.resourceId !== target.resourceId) {
      throw new Error("歌单封面引用已变化");
    }
    return { ...payload, cover: url };
  });
  const last = await allocateVersions(tx, target.userId, rows.length);
  const auth = { userId: target.userId, deviceId: "server:image-compression" };
  const entries: SyncChange[] = rows.map((row, index) => ({
    itemType: row.item_type, itemKey: row.item_key, action: "upsert", payload: payloads[index],
    opId: `cover-compression:${newFile.id}:${last - rows.length + index + 1}`, version: last - rows.length + index + 1,
    deviceId: auth.deviceId, clientUpdatedAt: row.client_updated_at, serverUpdatedAt: now,
  }));
  await insertItems(tx, auth, entries);
  await insertLogs(tx, auth, entries);
}

/** 调用前锁定归属用户或网盘曲目，引用更新和新文件登记在同一事务。 */
export async function replaceImageReference(tx: DbTransaction, target: ImageReference, oldFile: FileRecordInfo,
  newFile: FileRecordInfo, url: string, image: { width: number; height: number }, now: number) {
  if (target.kind === "avatar") {
    const changed = await tx.execute("UPDATE users SET avatar_key=?,avatar=?,updated_at=? WHERE id=? AND avatar_key=?",
      [newFile.objectKey, "/uploads/account-avatars/managed/" + newFile.id, now, target.userId, oldFile.objectKey]);
    if (!changed.affectedRows) throw new Error("用户已经更换头像");
    return;
  }
  if (target.kind === "playlist") {
    const changed = await tx.execute(
      "UPDATE playlist_cover_resources SET file_record_id=?,public_url=?,width=?,height=? WHERE id=? AND file_record_id=? AND state='ready'",
      [newFile.id, url, image.width, image.height, target.resourceId, oldFile.id]);
    if (!changed.affectedRows) throw new Error("歌单封面已变化");
    await updatePlaylistCoverSync(tx, target, newFile, url, now);
    return;
  }
  const changed = await tx.execute(
    "UPDATE cloud_music_assets SET file_record_id=?,updated_at=? WHERE id=? AND file_record_id=? AND is_current=1 AND deleted_at IS NULL",
    [newFile.id, now, target.assetId, oldFile.id]);
  if (!changed.affectedRows) throw new Error("网盘封面已变化");
  await bumpCloudMusicCacheRevision(tx);
}
