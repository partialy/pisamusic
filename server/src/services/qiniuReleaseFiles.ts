import { randomUUID } from "node:crypto";
import path from "node:path";
import { Readable } from "node:stream";
import * as qiniu from "qiniu";
import { configManager } from "../config/configManager";
import type { DesktopUpdateAssetType, ReleasePlatform } from "../db/configStore";

const PROVIDER = "qiniu" as const;
const DEFAULT_TOKEN_TTL_SECONDS = 3600;
const TOKEN_TTL_SECONDS = DEFAULT_TOKEN_TTL_SECONDS;
const DEFAULT_RELEASE_DOWNLOAD_TTL_SECONDS = 300;
export const DEFAULT_ACCOUNT_AVATAR_MAX_BYTES = 5 * 1024 * 1024;
const ALLOWED_EXTENSIONS: Record<ReleasePlatform, string[]> = {
  android: [".apk", ".aab"],
  desktop: [".exe", ".msi", ".zip", ".7z"],
};
const DESKTOP_UPDATE_ALLOWED_EXTENSIONS = [".yml", ".exe", ".blockmap"];
const ACCOUNT_AVATAR_ALLOWED_EXTENSIONS = [".jpg", ".jpeg", ".png", ".webp"];
const ACCOUNT_AVATAR_ALLOWED_MIME_TYPES = ["image/jpeg", "image/png", "image/webp"];
const ANNOUNCEMENT_IMAGE_MAX_SIZE = 10 * 1024 * 1024;
const ANNOUNCEMENT_IMAGE_ALLOWED_EXTENSIONS = [".jpg", ".jpeg", ".png", ".webp"];
const ANNOUNCEMENT_IMAGE_ALLOWED_MIME_TYPES = ["image/jpeg", "image/png", "image/webp"];
const FEEDBACK_REPLY_IMAGE_MAX_SIZE = 10 * 1024 * 1024;

export type QiniuUploadTokenInput = {
  platform: ReleasePlatform;
  fileName: string;
  fileSize: number;
  mimeType?: string;
};

export type DesktopUpdateUploadTokenInput = {
  version: string;
  platform: "win32";
  arch: "x64";
  fileType: DesktopUpdateAssetType;
  fileName: string;
  fileSize: number;
  mimeType?: string;
};

export type AccountAvatarUploadTokenInput = {
  userId: string;
  fileName: string;
  fileSize: number;
  mimeType?: string;
};

export type AnnouncementImageUploadTokenInput = {
  announcementId: string;
  fileName: string;
  fileSize: number;
  mimeType?: string;
};

export type FeedbackReplyImageUploadTokenInput = {
  feedbackId: string;
  fileName: string;
  fileSize: number;
  mimeType?: string;
};

export type QiniuUploadTokenInfo = {
  provider: typeof PROVIDER;
  uploadToken: string;
  uploadUrl: string;
  key: string;
  bucket: string;
  domain: string;
  cdnDomain: string;
  downloadUrl: string;
  expiresAt: number;
};

export type QiniuSpace = "release" | "public-image";

export type QiniuObjectStat = {
  bucket: string;
  key: string;
  hash: string;
  mimeType: string;
  fileSize: number;
};

export type FixedQiniuUploadTokenInput = {
  bucket: string;
  key: string;
  fileSize: number;
  mimeType?: string;
};

const SPACE_ENV_MAP: Record<QiniuSpace, { bucket: string; domain: string; cdnDomain: string }> = {
  release: { bucket: "QINIU_BUCKET", domain: "QINIU_DOMAIN", cdnDomain: "QINIU_DOMAIN_CDN" },
  "public-image": { bucket: "QINIU_PUBLIC_IMAGE_BUCKET", domain: "QINIU_PUBLIC_IMAGE_DOMAIN", cdnDomain: "QINIU_PUBLIC_IMAGE_DOMAIN_CDN" },
};

type SpaceConfig = { bucket: string; domain: string; cdnDomain: string; baseUrl: string };

function getSpaceConfig(space: QiniuSpace): SpaceConfig {
  const envMap = SPACE_ENV_MAP[space];
  const bucket = requireEnv(envMap.bucket);
  const domain = normalizeDomain(optionalEnv(envMap.domain));
  const cdnDomain = normalizeDomain(optionalEnv(envMap.cdnDomain));
  const baseUrl = cdnDomain || domain;
  if (!baseUrl) throw new Error(`缺少七牛配置：${envMap.domain} 或 ${envMap.cdnDomain}`);
  return { bucket, domain, cdnDomain, baseUrl };
}

function requireEnv(name: string): string {
  const value = String(process.env[name] ?? "").trim();
  if (!value) throw new Error(`缺少七牛配置：${name}`);
  return value;
}

function optionalEnv(name: string): string {
  return String(process.env[name] ?? "").trim();
}

function normalizeDomain(domain: string): string {
  let value = domain.trim();
  if (!value) return "";
  if (value.startsWith("//")) value = `https:${value}`;
  if (!/^https?:\/\//i.test(value)) value = `https://${value}`;
  return value.replace(/\/+$/, "");
}

function getMac(): qiniu.auth.digest.Mac {
  return new qiniu.auth.digest.Mac(requireEnv("QINIU_ACCESS_KEY"), requireEnv("QINIU_SECRET_KEY"));
}

function getUploadUrl(): string {
  return optionalEnv("QINIU_UPLOAD_URL") || "https://upload.qiniup.com";
}

function assertReleaseBucket(bucket: string): SpaceConfig {
  const config = getSpaceConfig("release");
  if (bucket !== config.bucket) throw new Error("七牛空间与服务端配置不一致");
  return config;
}

export function createFixedQiniuUploadToken(input: FixedQiniuUploadTokenInput): QiniuUploadTokenInfo {
  if (!input.key.trim()) throw new Error("七牛对象 Key 不能为空");
  if (!Number.isSafeInteger(input.fileSize) || input.fileSize <= 0) throw new Error("文件大小不正确");
  const { domain, cdnDomain } = assertReleaseBucket(input.bucket);
  const putPolicy = new qiniu.rs.PutPolicy({
    scope: `${input.bucket}:${input.key}`,
    insertOnly: 1,
    expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)","name":"$(x:name)"}',
  });
  return {
    provider: PROVIDER,
    uploadToken: putPolicy.uploadToken(getMac()),
    uploadUrl: getUploadUrl(),
    key: input.key,
    bucket: input.bucket,
    domain,
    cdnDomain,
    downloadUrl: "",
    expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000,
  };
}

function getExtension(fileName: string): string {
  return path.extname(fileName).toLowerCase();
}

export function validateReleaseFile(platform: ReleasePlatform, fileName: string, fileSize: number): void {
  if (!fileName.trim()) throw new Error("文件名不能为空");
  if (!Number.isFinite(fileSize) || fileSize <= 0) throw new Error("文件大小不正确");
  const ext = getExtension(fileName);
  if (!ALLOWED_EXTENSIONS[platform].includes(ext)) {
    throw new Error(`${platform === "desktop" ? "PC 版" : "Android"} 安装包仅支持 ${ALLOWED_EXTENSIONS[platform].join("、")}`);
  }
}

export function inferDesktopUpdateAssetType(fileName: string): DesktopUpdateAssetType {
  const lower = fileName.toLowerCase();
  if (lower === "latest.yml") return "latest-yml";
  if (lower.endsWith(".blockmap")) return "blockmap";
  return "installer";
}

export function validateDesktopUpdateAsset(fileName: string, fileSize: number): DesktopUpdateAssetType {
  if (!fileName.trim()) throw new Error("文件名不能为空");
  if (!Number.isFinite(fileSize) || fileSize <= 0) throw new Error("文件大小不正确");
  const ext = getExtension(fileName);
  if (!DESKTOP_UPDATE_ALLOWED_EXTENSIONS.includes(ext)) {
    throw new Error(`PC 自动更新文件仅支持 ${DESKTOP_UPDATE_ALLOWED_EXTENSIONS.join("、")}`);
  }
  const fileType = inferDesktopUpdateAssetType(fileName);
  if (fileType === "latest-yml" && fileName !== "latest.yml") throw new Error("YML 文件名必须是 latest.yml");
  return fileType;
}

function buildObjectKey(platform: ReleasePlatform, fileName: string): string {
  const ext = getExtension(fileName);
  const day = new Date().toISOString().slice(0, 10).replace(/-/g, "");
  return `pisamusic/releases/${platform}/${day}/${randomUUID()}${ext}`;
}

function buildDesktopUpdateObjectKey(input: DesktopUpdateUploadTokenInput): string {
  const ext = getExtension(input.fileName);
  const safeName = input.fileName.replace(/[^A-Za-z0-9._-]/g, "_");
  return `pisamusic/desktop-updates/${input.platform}/${input.arch}/${encodeURIComponent(input.version)}/${randomUUID()}-${safeName || `asset${ext}`}`;
}

function buildAccountAvatarObjectKey(input: AccountAvatarUploadTokenInput): string {
  const ext = getExtension(input.fileName);
  return `pisamusic/account-avatars/${input.userId}/${randomUUID()}${ext}`;
}

function buildAnnouncementImageObjectKey(input: AnnouncementImageUploadTokenInput): string {
  const ext = getExtension(input.fileName);
  return `pisamusic/announcements/${encodeURIComponent(input.announcementId)}/${randomUUID()}${ext}`;
}

export function buildUrl(key: string, space: QiniuSpace): string {
  const { baseUrl } = getSpaceConfig(space);
  return `${baseUrl}/${key.split("/").map(encodeURIComponent).join("/")}`;
}

export function buildReleaseFileDownloadPath(fileId: string): string {
  return `/api/config/release-files/${encodeURIComponent(fileId)}/download`;
}

export function createQiniuUploadToken(input: QiniuUploadTokenInput): QiniuUploadTokenInfo {
  validateReleaseFile(input.platform, input.fileName, input.fileSize);
  const { bucket, domain, cdnDomain } = getSpaceConfig("release");
  const key = buildObjectKey(input.platform, input.fileName);
  const putPolicy = new qiniu.rs.PutPolicy({
    scope: `${bucket}:${key}`,
    insertOnly: 1,
    expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)","name":"$(x:name)"}',
  });
  return {
    provider: PROVIDER,
    uploadToken: putPolicy.uploadToken(getMac()),
    uploadUrl: getUploadUrl(),
    key,
    bucket,
    domain,
    cdnDomain,
    downloadUrl: "",
    expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000,
  };
}

export function createDesktopUpdateUploadToken(input: DesktopUpdateUploadTokenInput): QiniuUploadTokenInfo {
  validateDesktopUpdateAsset(input.fileName, input.fileSize);
  const { bucket, domain, cdnDomain } = getSpaceConfig("release");
  const key = buildDesktopUpdateObjectKey(input);
  const putPolicy = new qiniu.rs.PutPolicy({
    scope: `${bucket}:${key}`,
    insertOnly: 1,
    expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)","name":"$(x:name)"}',
  });
  return {
    provider: PROVIDER,
    uploadToken: putPolicy.uploadToken(getMac()),
    uploadUrl: getUploadUrl(),
    key,
    bucket,
    domain,
    cdnDomain,
    downloadUrl: "",
    expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000,
  };
}

export function isAccountAvatarObjectKey(userId: string, key: string): boolean {
  return key.startsWith(`pisamusic/account-avatars/${userId}/`) && ACCOUNT_AVATAR_ALLOWED_EXTENSIONS.includes(getExtension(key));
}

export function getAccountAvatarMaxBytes(): number {
  return configManager.get("storage.accountAvatarMaxBytes", DEFAULT_ACCOUNT_AVATAR_MAX_BYTES);
}

export function validateAccountAvatarFile(fileName: string, fileSize: number, mimeType?: string): void {
  if (!fileName.trim()) throw new Error("头像文件名不能为空");
  if (!Number.isFinite(fileSize) || fileSize <= 0) throw new Error("头像文件大小不正确");
  const maxBytes = getAccountAvatarMaxBytes();
  if (fileSize > maxBytes) {
    const maxMb = Number((maxBytes / (1024 * 1024)).toFixed(2));
    throw new Error(`头像文件不能超过 ${maxMb}MB`);
  }
  const ext = getExtension(fileName);
  if (!ACCOUNT_AVATAR_ALLOWED_EXTENSIONS.includes(ext)) {
    throw new Error("头像仅支持 jpg、png、webp");
  }
  const normalizedMime = (mimeType ?? "").trim().toLowerCase();
  if (normalizedMime && !ACCOUNT_AVATAR_ALLOWED_MIME_TYPES.includes(normalizedMime)) {
    throw new Error("头像文件类型不支持");
  }
}

export function createAccountAvatarUploadToken(input: AccountAvatarUploadTokenInput): QiniuUploadTokenInfo {
  validateAccountAvatarFile(input.fileName, input.fileSize, input.mimeType);
  const { bucket, domain, cdnDomain } = getSpaceConfig("public-image");
  const key = buildAccountAvatarObjectKey(input);
  const putPolicy = new qiniu.rs.PutPolicy({
    scope: `${bucket}:${key}`,
    insertOnly: 1,
    expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)","name":"$(x:name)"}',
  });
  return {
    provider: PROVIDER,
    uploadToken: putPolicy.uploadToken(getMac()),
    uploadUrl: getUploadUrl(),
    key,
    bucket,
    domain,
    cdnDomain,
    downloadUrl: buildUrl(key, "public-image"),
    expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000,
  };
}

export function validateAnnouncementImageFile(fileName: string, fileSize: number, mimeType?: string): void {
  if (!fileName.trim()) throw new Error("公告图片文件名不能为空");
  if (!Number.isFinite(fileSize) || fileSize <= 0 || fileSize > ANNOUNCEMENT_IMAGE_MAX_SIZE) {
    throw new Error("公告图片大小必须在 1B 至 10MB 之间");
  }
  const ext = getExtension(fileName);
  if (!ANNOUNCEMENT_IMAGE_ALLOWED_EXTENSIONS.includes(ext)) {
    throw new Error("公告图片仅支持 jpg、png、webp");
  }
  const normalizedMime = (mimeType ?? "").trim().toLowerCase();
  if (normalizedMime && !ANNOUNCEMENT_IMAGE_ALLOWED_MIME_TYPES.includes(normalizedMime)) {
    throw new Error("公告图片类型不支持");
  }
}

export function createAnnouncementImageUploadToken(input: AnnouncementImageUploadTokenInput): QiniuUploadTokenInfo {
  if (!/^[A-Za-z0-9._-]{1,120}$/.test(input.announcementId)) throw new Error("公告 ID 格式不正确");
  validateAnnouncementImageFile(input.fileName, input.fileSize, input.mimeType);
  const { bucket, domain, cdnDomain } = getSpaceConfig("public-image");
  const key = buildAnnouncementImageObjectKey(input);
  const putPolicy = new qiniu.rs.PutPolicy({
    scope: `${bucket}:${key}`,
    insertOnly: 1,
    expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)","name":"$(x:name)"}',
  });
  return {
    provider: PROVIDER,
    uploadToken: putPolicy.uploadToken(getMac()),
    uploadUrl: getUploadUrl(),
    key,
    bucket,
    domain,
    cdnDomain,
    downloadUrl: buildUrl(key, "public-image"),
    expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000,
  };
}

export function validateFeedbackReplyImageFile(fileName: string, fileSize: number, mimeType?: string): void {
  if (!fileName.trim()) throw new Error("反馈回复图片文件名不能为空");
  if (!Number.isFinite(fileSize) || fileSize <= 0 || fileSize > FEEDBACK_REPLY_IMAGE_MAX_SIZE) {
    throw new Error("反馈回复单张图片大小必须在 1B 至 10MB 之间");
  }
  const ext = getExtension(fileName);
  if (!ANNOUNCEMENT_IMAGE_ALLOWED_EXTENSIONS.includes(ext)) {
    throw new Error("反馈回复图片仅支持 jpg、png、webp");
  }
  const normalizedMime = (mimeType ?? "").trim().toLowerCase();
  if (normalizedMime && !ANNOUNCEMENT_IMAGE_ALLOWED_MIME_TYPES.includes(normalizedMime)) {
    throw new Error("反馈回复图片类型不支持");
  }
}

export function buildFeedbackReplyImageObjectKey(feedbackId: string, fileName: string): string {
  const ext = getExtension(fileName);
  return `pisamusic/feedback/${encodeURIComponent(feedbackId)}/reply/${randomUUID()}${ext}`;
}

export function createFeedbackReplyImageUploadToken(input: FeedbackReplyImageUploadTokenInput): QiniuUploadTokenInfo {
  if (!/^[A-Za-z0-9._-]{1,128}$/.test(input.feedbackId)) throw new Error("反馈 ID 格式不正确");
  validateFeedbackReplyImageFile(input.fileName, input.fileSize, input.mimeType);
  const { bucket, domain, cdnDomain } = getSpaceConfig("public-image");
  const key = buildFeedbackReplyImageObjectKey(input.feedbackId, input.fileName);
  const putPolicy = new qiniu.rs.PutPolicy({
    scope: `${bucket}:${key}`,
    insertOnly: 1,
    expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)","name":"$(x:name)"}',
  });
  return {
    provider: PROVIDER,
    uploadToken: putPolicy.uploadToken(getMac()),
    uploadUrl: getUploadUrl(),
    key,
    bucket,
    domain,
    cdnDomain,
    downloadUrl: buildUrl(key, "public-image"),
    expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000,
  };
}

function isQiniuNotFoundError(error: unknown): boolean {
  if (!error || typeof error !== "object") return false;
  const e = error as { code?: unknown; statusCode?: unknown; resp?: { statusCode?: unknown } };
  return e.code === 612 || e.statusCode === 612 || e.resp?.statusCode === 612;
}

export async function deleteQiniuObject(bucket: string, key: string): Promise<void> {
  const bucketManager = new qiniu.rs.BucketManager(getMac(), new qiniu.conf.Config({ useHttpsDomain: true }));
  try {
    const result = await bucketManager.delete(bucket, key);
    const statusCode = result.resp.statusCode;
    if (statusCode !== 200 && statusCode !== 612) {
      throw new Error(`七牛删除失败：HTTP ${statusCode}`);
    }
  } catch (e) {
    if (isQiniuNotFoundError(e)) return;
    throw e;
  }
}

export async function statQiniuObject(bucket: string, key: string): Promise<QiniuObjectStat> {
  return (await statQiniuObjectInSpace("release", bucket, key));
}

export async function updateQiniuObjectMimeType(bucket: string, key: string, mimeType: string): Promise<void> {
  assertReleaseBucket(bucket);
  const bucketManager = new qiniu.rs.BucketManager(getMac(), new qiniu.conf.Config({ useHttpsDomain: true }));
  const result = await bucketManager.changeMime(bucket, key, mimeType);
  if (result.resp.statusCode !== 200) throw new Error(`七牛更新文件类型失败：HTTP ${result.resp.statusCode}`);
}

export async function statQiniuObjectInSpace(space: QiniuSpace, bucket: string, key: string): Promise<QiniuObjectStat> {
  if (!key.trim()) throw new Error("七牛对象 Key 不能为空");
  const config = getSpaceConfig(space);
  if (bucket !== config.bucket) throw new Error("七牛空间与服务端配置不一致");
  const bucketManager = new qiniu.rs.BucketManager(getMac(), new qiniu.conf.Config({ useHttpsDomain: true }));
  const result = await bucketManager.stat(bucket, key);
  if (result.resp.statusCode !== 200) throw new Error(`七牛对象核验失败：HTTP ${result.resp.statusCode}`);
  const fileSize = Number(result.data.fsize);
  const hash = String(result.data.hash ?? "").trim();
  const mimeType = String(result.data.mimeType ?? "").trim().toLowerCase();
  if (!Number.isSafeInteger(fileSize) || fileSize < 0 || !hash || !mimeType) {
    throw new Error("七牛对象元信息不完整");
  }
  return { bucket, key, hash, mimeType, fileSize };
}

export async function uploadQiniuBuffer(input: FixedQiniuUploadTokenInput & { data: Buffer }): Promise<QiniuObjectStat> {
  if (input.data.byteLength !== input.fileSize) throw new Error("待上传文件大小与声明不一致");
  const token = createFixedQiniuUploadToken(input);
  const uploader = new qiniu.form_up.FormUploader(new qiniu.conf.Config({ useHttpsDomain: true }));
  const putExtra = new qiniu.form_up.PutExtra(undefined, undefined, input.mimeType);
  const result = await uploader.putStream(token.uploadToken, input.key, Readable.from(input.data), putExtra);
  if (result.resp.statusCode !== 200) throw new Error(`七牛上传失败：HTTP ${result.resp.statusCode}`);
  return (await statQiniuObject(input.bucket, input.key));
}

export async function deleteAccountAvatarObject(key: string): Promise<void> {
  await deleteQiniuObject(getSpaceConfig("public-image").bucket, key);
}

export function createPrivateQiniuDownloadUrl(key: string, ttlSeconds?: number): string {
  const actualTtl = ttlSeconds !== undefined
    ? ttlSeconds
    : configManager.get("storage.releaseDownloadUrlTtlSeconds", DEFAULT_RELEASE_DOWNLOAD_TTL_SECONDS);
  const { baseUrl } = getSpaceConfig("release");
  return signQiniuDownloadUrl(baseUrl, key, actualTtl);
}

export function createPrivateQiniuDownloadUrlForBucket(bucket: string, key: string, ttlSeconds?: number, preferOrigin = false): string {
  const { domain, baseUrl } = assertReleaseBucket(bucket);
  const actualTtl = ttlSeconds !== undefined
    ? ttlSeconds
    : configManager.get("storage.releaseDownloadUrlTtlSeconds", DEFAULT_RELEASE_DOWNLOAD_TTL_SECONDS);
  if (!Number.isSafeInteger(actualTtl) || actualTtl <= 0 || actualTtl > 86400) {
    throw new Error("七牛临时下载有效期不正确");
  }
  return signQiniuDownloadUrl(preferOrigin ? domain || baseUrl : baseUrl, key, actualTtl);
}

function signQiniuDownloadUrl(baseUrl: string, key: string, ttlSeconds: number): string {
  const deadline = Math.floor(Date.now() / 1000) + ttlSeconds;
  const bucketManager = new qiniu.rs.BucketManager(getMac(), new qiniu.conf.Config({ useHttpsDomain: true }));
  return bucketManager.privateDownloadUrl(baseUrl, key, deadline);
}

export function createReleaseDownloadUrl(key: string, ttlSeconds?: number): string {
  return createPrivateQiniuDownloadUrl(key, ttlSeconds);
}

export function createAppShareIconUploadToken(input: { fileName: string; fileSize: number; mimeType: string }): QiniuUploadTokenInfo {
  const { bucket, domain, cdnDomain } = getSpaceConfig("public-image");
  const key = "pisamusic/app-share-icons/" + randomUUID() + getExtension(input.fileName);
  const policy = new qiniu.rs.PutPolicy({ scope: bucket + ":" + key, insertOnly: 1, expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize, mimeLimit: "image/jpeg;image/png;image/webp", detectMime: 1,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)"}' });
  return { provider: PROVIDER, uploadToken: policy.uploadToken(getMac()), uploadUrl: getUploadUrl(), key, bucket,
    domain, cdnDomain, downloadUrl: buildUrl(key, "public-image"), expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000 };
}

export function createSidebarMenuIconUploadToken(input: { fileName: string; fileSize: number; mimeType: string }): QiniuUploadTokenInfo {
  const { bucket, domain, cdnDomain } = getSpaceConfig("public-image");
  const key = "pisamusic/sidebar-menu-icons/" + randomUUID() + getExtension(input.fileName);
  const policy = new qiniu.rs.PutPolicy({ scope: bucket + ":" + key, insertOnly: 1, expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize, mimeLimit: "image/jpeg;image/png;image/webp", detectMime: 1,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)"}' });
  return { provider: PROVIDER, uploadToken: policy.uploadToken(getMac()), uploadUrl: getUploadUrl(), key, bucket,
    domain, cdnDomain, downloadUrl: buildUrl(key, "public-image"), expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000 };
}

/** 仅供账号歌单封面；调用方在返回凭证前持久化会话和 pending 对象账本。 */
export function createPlaylistCoverUploadToken(input: { userId: string; playlistId: string; uploadId: string; editGeneration: string; fileName: string; fileSize: number }): QiniuUploadTokenInfo {
  const { bucket, domain, cdnDomain } = getSpaceConfig("public-image");
  const key = `pisamusic/playlist-covers/${encodeURIComponent(input.userId)}/${encodeURIComponent(input.playlistId)}/${input.uploadId}-${encodeURIComponent(input.editGeneration)}${getExtension(input.fileName)}`;
  const policy = new qiniu.rs.PutPolicy({ scope: `${bucket}:${key}`, insertOnly: 1, expires: TOKEN_TTL_SECONDS,
    fsizeLimit: input.fileSize, mimeLimit: "image/jpeg;image/png;image/webp", detectMime: 1,
    returnBody: '{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)"}' });
  return { provider: PROVIDER, uploadToken: policy.uploadToken(getMac()), uploadUrl: getUploadUrl(), key, bucket,
    domain, cdnDomain, downloadUrl: buildUrl(key, "public-image"), expiresAt: Date.now() + TOKEN_TTL_SECONDS * 1000 };
}

/** FAQ 固定对象凭证，调用方须在返回前登记 pending 账本。 */
export function createFaqImageUploadToken(input: { faqId: string; fileName: string; fileSize: number }): QiniuUploadTokenInfo {
  if(!/^[0-9a-f-]{36}$/.test(input.faqId))throw new Error("问题标识无效");
  const {bucket,domain,cdnDomain}=getSpaceConfig("public-image");
  const key="pisamusic/faqs/"+input.faqId+"/"+randomUUID()+getExtension(input.fileName);
  const policy=new qiniu.rs.PutPolicy({scope:bucket+":"+key,insertOnly:1,expires:TOKEN_TTL_SECONDS,
    fsizeLimit:input.fileSize,mimeLimit:"image/jpeg;image/png;image/webp",detectMime:1,
    returnBody:'{"key":"$(key)","hash":"$(etag)","fsize":$(fsize),"bucket":"$(bucket)"}'});
  return {provider:PROVIDER,uploadToken:policy.uploadToken(getMac()),uploadUrl:getUploadUrl(),key,bucket,domain,cdnDomain,downloadUrl:buildUrl(key,"public-image"),expiresAt:Date.now()+TOKEN_TTL_SECONDS*1000};
}
