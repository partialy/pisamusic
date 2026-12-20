import { randomUUID } from "node:crypto";
import type { DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import { createFileRecord, readFileRecordById } from "../../db/files/fileRecordStore";
import { readStorageUpload } from "../../db/storageUploadStore";
import { publicAccountAvatarUrl, type UserRecord } from "../../db/userStore";
import { isAccountBanned, type AccountRestriction } from "../userAccountPolicy";
import { defaultAccountAvatarUrl } from "../defaultAccountAvatarService";
import { publicStorageUrl } from "../storage/objectStorage";
import { preparePublicImageUpload, publicImageMimeType, readPublicImageInfo } from "../storage/publicImages";
import { verifyStorageUpload } from "../storage/storageUploads";
import {
  IM_DEFAULT_OFFICIAL_NICKNAME,
  ImError,
  type ImPeerProfile,
  type ImSettingsRecord,
  type ImUserDetailDto,
} from "./imTypes";

const CONTEXT = "im-official-avatar";
const PREFIX = "pisamusic/im-official-avatars/";
const MAX_BYTES = 2 * 1024 * 1024;
const UUID_RE = /^[a-f0-9-]{36}$/;
const ALLOWED_FORMATS = new Set(["jpeg", "png", "webp"]);
const ALLOWED_MIMES = new Set(["image/jpeg", "image/png", "image/webp"]);

export function imManagedAvatarUrl(fileId: string): string {
  return `/uploads/account-avatars/managed/${fileId}`;
}

export async function isProtectedImAvatar(fileId: string, db: DbTransaction = getAppDb()): Promise<boolean> {
  const current = await db.queryOne<{ id: number }>(
    "SELECT id FROM im_settings WHERE official_avatar_file_id = ? LIMIT 1",
    [fileId],
  );
  if (current) return true;
  const archived = await db.queryOne<{ author_epoch: number }>(
    "SELECT author_epoch FROM im_author_channel_profiles WHERE avatar_file_id = ? LIMIT 1",
    [fileId],
  );
  return Boolean(archived);
}

export async function validateOfficialAvatarFileId(fileId: string, db: DbTransaction = getAppDb()): Promise<string> {
  const trimmed = fileId.trim();
  if (!UUID_RE.test(trimmed)) {
    throw new ImError("IM_INVALID_PARAM", "官方头像文件标识无效", 400);
  }
  const row = await db.queryOne<{
    id: string;
    usage_type: string;
    owner_type: string;
    asset_type: string;
    status: string;
    object_key: string;
  }>(
    "SELECT id, usage_type, owner_type, asset_type, status, object_key FROM file_records WHERE id = ?",
    [trimmed],
  );
  if (
    !row ||
    row.status !== "uploaded" ||
    row.usage_type !== "account-avatar" ||
    row.owner_type !== "system" ||
    row.asset_type !== "im-official-avatar" ||
    !row.object_key.startsWith(PREFIX)
  ) {
    throw new ImError("IM_INVALID_PARAM", "所选官方头像资源不存在或不属于受管官方头像", 400);
  }
  return trimmed;
}

export async function createImOfficialAvatarToken(body: unknown, owner: string) {
  const b = (body && typeof body === "object" ? body : {}) as Record<string, unknown>;
  const fileName = typeof b.fileName === "string" ? b.fileName.trim() : "official-avatar.png";
  const fileSize = Number(b.fileSize);
  const mimeType = publicImageMimeType(fileName, typeof b.mimeType === "string" ? b.mimeType : undefined);
  if (!Number.isSafeInteger(fileSize) || fileSize <= 0 || fileSize > MAX_BYTES) {
    throw new ImError("IM_INVALID_PARAM", "官方头像文件大小必须在 2MB 以内", 400);
  }
  if (!ALLOWED_MIMES.has(mimeType)) {
    throw new ImError("IM_INVALID_PARAM", "官方头像仅支持 PNG、JPEG 或 WebP 格式", 400);
  }
  const ext = mimeType === "image/png" ? "png" : mimeType === "image/webp" ? "webp" : "jpg";
  return preparePublicImageUpload(owner, CONTEXT, `${PREFIX}${randomUUID()}.${ext}`, fileSize, mimeType);
}

export async function completeImOfficialAvatarUpload(
  body: unknown,
  owner: string,
): Promise<{ fileId: string; avatarUrl: string }> {
  const b = (body && typeof body === "object" ? body : {}) as Record<string, unknown>;
  const sessionId = typeof b.sessionId === "string" ? b.sessionId.trim() : "";
  if (!UUID_RE.test(sessionId)) {
    throw new ImError("IM_INVALID_PARAM", "上传会话无效", 400);
  }
  const existing = await readFileRecordById(sessionId);
  if (
    existing &&
    existing.status === "uploaded" &&
    existing.usageType === "account-avatar" &&
    existing.ownerType === "system" &&
    existing.assetType === "im-official-avatar" &&
    existing.objectKey.startsWith(PREFIX)
  ) {
    return { fileId: existing.id, avatarUrl: imManagedAvatarUrl(existing.id) };
  }
  const session = await readStorageUpload(sessionId);
  if (!session || session.owner !== owner || session.context_key !== CONTEXT || !session.object_key.startsWith(PREFIX)) {
    throw new ImError("IM_INVALID_PARAM", "上传会话不属于官方头像", 400);
  }
  const { object, stat } = await verifyStorageUpload(sessionId, owner, CONTEXT);
  if (stat.fileSize <= 0 || stat.fileSize > MAX_BYTES || !ALLOWED_MIMES.has(stat.mimeType)) {
    throw new ImError("IM_INVALID_PARAM", "官方头像文件大小或格式不合法", 400);
  }
  const info = await readPublicImageInfo(object, stat.fileSize);
  if (!ALLOWED_FORMATS.has(info.format) || info.width > 1024 || info.height > 1024) {
    throw new ImError("IM_INVALID_PARAM", "官方头像尺寸不得超过 1024×1024，且须为 PNG/JPEG/WebP", 400);
  }
  const publicUrl = new URL(publicStorageUrl(object));
  if (publicUrl.protocol !== "https:" || publicUrl.username || publicUrl.password) {
    throw new ImError("IM_INVALID_PARAM", "请配置 HTTPS 公共图片域名", 400);
  }
  const file = await createFileRecord({
    ...object,
    id: sessionId,
    usageType: "account-avatar",
    ownerType: "system",
    platform: "",
    version: "",
    assetType: "im-official-avatar",
    hash: stat.hash,
    fileName: object.objectKey.split("/").at(-1) ?? "official-avatar",
    mimeType: stat.mimeType,
    fileSize: stat.fileSize,
  });
  return { fileId: file.id, avatarUrl: imManagedAvatarUrl(file.id) };
}

export type ImUserSnapshot = Pick<
  UserRecord,
  "id" | "username" | "nickname" | "avatar" | "avatarKey" | "updatedAt" | "accountStatus" | "banExpiresAt"
>;

type ImUserRow = {
  id: string;
  username: string;
  display_name: string | null;
  avatar: string;
  avatar_key: string;
  updated_at: number;
  account_status: AccountRestriction["accountStatus"] | null;
  ban_expires_at: number | null;
};

function mapImUserRow(row: ImUserRow): ImUserSnapshot {
  return {
    id: String(row.id),
    username: String(row.username ?? ""),
    nickname: row.display_name?.trim() || String(row.username ?? ""),
    avatar: String(row.avatar ?? ""),
    avatarKey: String(row.avatar_key || "default"),
    updatedAt: Number(row.updated_at) || 0,
    accountStatus: row.account_status ?? "active",
    banExpiresAt: row.ban_expires_at == null ? null : Number(row.ban_expires_at),
  };
}

export async function readImUserById(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImUserSnapshot | null> {
  if (!userId) return null;
  const row = await db.queryOne<ImUserRow>(
    `SELECT id, username, display_name, avatar, avatar_key, updated_at, account_status, ban_expires_at
     FROM users WHERE id = ?`,
    [userId],
  );
  return row ? mapImUserRow(row) : null;
}

export async function getImUserDetail(
  targetUserId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImUserDetailDto> {
  const cleanId = targetUserId.trim();
  if (!cleanId) {
    throw new ImError("IM_INVALID_PARAM", "缺少目标用户 ID", 400);
  }
  const row = await db.queryOne<{
    id: string;
    username: string;
    display_name: string | null;
    phone: string | null;
    email: string;
    avatar: string;
    avatar_key: string;
    updated_at: number;
  }>(
    `SELECT id, username, display_name, phone, email, avatar, avatar_key, updated_at
     FROM users WHERE id = ?`,
    [cleanId],
  );
  if (!row) {
    throw new ImError("IM_NOT_FOUND", "用户不存在", 404);
  }
  const rawEmail = String(row.email ?? "").trim();
  const normalizedEmail = rawEmail.toLowerCase().endsWith("@phone.invalid") ? "" : rawEmail;
  const normalizedPhone = row.phone?.trim() || null;
  const username = String(row.username ?? "");
  const displayName = row.display_name?.trim() || username || "用户";
  const avatarUrl =
    publicAccountAvatarUrl({
      id: String(row.id),
      avatar: String(row.avatar ?? ""),
      avatarKey: String(row.avatar_key || "default"),
      updatedAt: Number(row.updated_at) || 0,
    }) || defaultAccountAvatarUrl();
  return {
    userId: String(row.id),
    username,
    displayName,
    phone: normalizedPhone,
    email: normalizedEmail,
    avatarUrl,
  };
}

export async function readImUsersByIds(
  userIds: readonly string[],
  db: DbTransaction = getAppDb(),
): Promise<Map<string, ImUserSnapshot>> {
  const unique = [...new Set(userIds.filter((id) => Boolean(id)))];
  const map = new Map<string, ImUserSnapshot>();
  if (!unique.length) return map;
  const rows = await db.query<ImUserRow>(
    `SELECT id, username, display_name, avatar, avatar_key, updated_at, account_status, ban_expires_at
     FROM users WHERE id IN (${unique.map(() => "?").join(",")})`,
    unique,
  );
  for (const row of rows) {
    const mapped = mapImUserRow(row);
    map.set(mapped.id, mapped);
  }
  return map;
}

export function isImUserBanned(user: ImUserSnapshot | null): boolean {
  if (!user) return true;
  return isAccountBanned(user);
}

export function resolveInheritedAuthorProfile(authorUser: ImUserSnapshot | null): {
  displayName: string;
  avatarUrl: string;
} {
  if (!authorUser) {
    return {
      displayName: IM_DEFAULT_OFFICIAL_NICKNAME,
      avatarUrl: defaultAccountAvatarUrl(),
    };
  }
  const displayName = authorUser.nickname?.trim() || authorUser.username?.trim() || IM_DEFAULT_OFFICIAL_NICKNAME;
  const avatarUrl = publicAccountAvatarUrl(authorUser) || defaultAccountAvatarUrl();
  return { displayName, avatarUrl };
}

export function resolveEffectiveOfficialProfile(
  settings: ImSettingsRecord,
  authorUser: ImUserSnapshot | null,
): ImPeerProfile {
  const inherited = resolveInheritedAuthorProfile(authorUser);
  const displayName = settings.officialNicknameOverride?.trim() || inherited.displayName;
  const avatarUrl = settings.officialAvatarFileId
    ? imManagedAvatarUrl(settings.officialAvatarFileId)
    : inherited.avatarUrl;
  return {
    userId: settings.authorUserId ?? authorUser?.id ?? "",
    displayName,
    avatarUrl,
    isOfficial: true,
    profileRevision: settings.profileRevision,
  };
}

export function resolveNormalUserPeerProfile(user: ImUserSnapshot | null, fallbackUserId: string): ImPeerProfile {
  if (!user) {
    return {
      userId: fallbackUserId,
      displayName: "已注销用户",
      avatarUrl: defaultAccountAvatarUrl(),
      isOfficial: false,
      profileRevision: 0,
    };
  }
  return {
    userId: user.id,
    displayName: user.nickname?.trim() || user.username?.trim() || "用户",
    avatarUrl: publicAccountAvatarUrl(user) || defaultAccountAvatarUrl(),
    isOfficial: false,
    profileRevision: Math.max(0, Number(user.updatedAt) || 0),
  };
}

export interface AuthorChannelProfileSnapshot {
  authorEpoch: number;
  authorUserId: string;
  displayName: string;
  avatarFileId: string | null;
  avatarUrl: string;
  profileRevision: number;
  archivedAt: number;
}

export async function upsertChannelProfileSnapshotTx(
  tx: DbTransaction,
  snapshot: AuthorChannelProfileSnapshot,
  now: number,
): Promise<void> {
  const existing = await tx.queryOne<{ author_epoch: number }>(
    "SELECT author_epoch FROM im_author_channel_profiles WHERE author_epoch = ?",
    [snapshot.authorEpoch],
  );
  if (existing) {
    await tx.execute(
      `UPDATE im_author_channel_profiles
       SET author_user_id = ?, display_name = ?, avatar_file_id = ?, avatar_url = ?,
           profile_revision = ?, archived_at = ?, updated_at = ?
       WHERE author_epoch = ?`,
      [
        snapshot.authorUserId,
        snapshot.displayName,
        snapshot.avatarFileId,
        snapshot.avatarUrl,
        snapshot.profileRevision,
        snapshot.archivedAt,
        now,
        snapshot.authorEpoch,
      ],
    );
  } else {
    await tx.execute(
      `INSERT INTO im_author_channel_profiles
       (author_epoch, author_user_id, display_name, avatar_file_id, avatar_url, profile_revision, archived_at, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      [
        snapshot.authorEpoch,
        snapshot.authorUserId,
        snapshot.displayName,
        snapshot.avatarFileId,
        snapshot.avatarUrl,
        snapshot.profileRevision,
        snapshot.archivedAt,
        now,
        now,
      ],
    );
  }
}

export async function readChannelProfileSnapshots(
  epochs: readonly number[],
  db: DbTransaction = getAppDb(),
): Promise<Map<number, AuthorChannelProfileSnapshot>> {
  const unique = [...new Set(epochs.filter((n) => Number.isSafeInteger(n) && n > 0))];
  const result = new Map<number, AuthorChannelProfileSnapshot>();
  if (!unique.length) return result;
  const rows = await db.query<{
    author_epoch: number;
    author_user_id: string;
    display_name: string;
    avatar_file_id: string | null;
    avatar_url: string;
    profile_revision: number;
    archived_at: number;
  }>(
    `SELECT author_epoch, author_user_id, display_name, avatar_file_id, avatar_url, profile_revision, archived_at
     FROM im_author_channel_profiles
     WHERE author_epoch IN (${unique.map(() => "?").join(",")})`,
    unique,
  );
  for (const row of rows) {
    const avatarFileId = row.avatar_file_id || null;
    result.set(Number(row.author_epoch), {
      authorEpoch: Number(row.author_epoch),
      authorUserId: row.author_user_id,
      displayName: row.display_name || IM_DEFAULT_OFFICIAL_NICKNAME,
      avatarFileId,
      avatarUrl: avatarFileId ? imManagedAvatarUrl(avatarFileId) : (row.avatar_url || defaultAccountAvatarUrl()),
      profileRevision: Number(row.profile_revision) || 1,
      archivedAt: Number(row.archived_at) || 0,
    });
  }
  return result;
}
