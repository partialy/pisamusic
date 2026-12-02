import { randomUUID } from "node:crypto";
import path from "node:path";
import { configManager } from "../config/configManager";
import {
  confirmCloudMusicAsset,
  readCloudMusicTrack,
  reserveCloudMusicAsset,
  type CloudMusicAssetKind,
  type CloudMusicReservedAsset,
} from "../db/cloudMusicStore";
import { readFileRecordById } from "../db/configStore";
import { updateQiniuObjectMimeType } from "./qiniuReleaseFiles";
import { readStorageUploadAt } from "../db/storageUploadStore";
import { deleteStorageObject, isPublicStorageObject, putStorageBuffer, qiniuSpace, statStorageObject, storageReadUrl, storageTarget } from "./storage/objectStorage";
import { createStorageUpload, verifyStorageUpload } from "./storage/storageUploads";
import type { StorageObject, StorageProvider } from "./storage/types";

export const CLOUD_MUSIC_AUDIO_MAX_SIZE = 500 * 1024 * 1024;
export const CLOUD_MUSIC_COVER_MAX_SIZE = 10 * 1024 * 1024;
export const CLOUD_MUSIC_LYRICS_MAX_SIZE = 2 * 1024 * 1024;
export const DEFAULT_CLOUD_MUSIC_ASSET_URL_TTL_SECONDS = 3600;
export const CLOUD_MUSIC_DEFAULT_COVER_PATH = "/static/cloud-music/default-cover.svg";

export function getCloudMusicAudioMaxBytes(): number {
  return configManager.get("storage.cloudMusicAudioMaxBytes", CLOUD_MUSIC_AUDIO_MAX_SIZE);
}

export function getCloudMusicCoverMaxBytes(): number {
  return configManager.get("storage.cloudMusicCoverMaxBytes", CLOUD_MUSIC_COVER_MAX_SIZE);
}

export function getCloudMusicAssetUrlTtlSeconds(): number {
  return configManager.get("storage.cloudMusicAssetUrlTtlSeconds", DEFAULT_CLOUD_MUSIC_ASSET_URL_TTL_SECONDS);
}

export function getCloudMusicAssetMaxSize(kind: CloudMusicAssetKind): number {
  if (kind === "audio") return getCloudMusicAudioMaxBytes();
  if (kind === "cover-uploaded" || kind === "cover-extracted") return getCloudMusicCoverMaxBytes();
  return CLOUD_MUSIC_LYRICS_MAX_SIZE;
}

const LYRIC_EXTENSIONS = [".lrc", ".txt", ".krc", ".yrc"];

const ASSET_ALLOWED_EXTENSIONS: Record<Exclude<CloudMusicAssetKind, "cover-uploaded">, readonly string[]> = {
  audio: [".mp3", ".flac", ".m4a", ".mp4", ".aac", ".ogg", ".opus", ".wav"],
  "cover-extracted": [".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif"],
  lyrics: LYRIC_EXTENSIONS,
};

const COVER_MIME_EXTENSIONS = {
  "image/jpeg": ".jpg",
  "image/png": ".png",
  "image/webp": ".webp",
  "image/gif": ".gif",
  "image/bmp": ".bmp",
  "image/avif": ".avif",
} as const;

export type CloudMusicCoverMimeType = keyof typeof COVER_MIME_EXTENSIONS;
export type CloudMusicLyricsFormat = "lrc" | "txt" | "krc" | "yrc";

const COVER_EXTENSION_MIME_TYPES: Record<string, CloudMusicCoverMimeType> = {
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".png": "image/png",
  ".webp": "image/webp",
  ".gif": "image/gif",
  ".bmp": "image/bmp",
  ".avif": "image/avif",
};

export type CloudMusicFileLocation = StorageObject;

export type CloudMusicFileInfo = CloudMusicFileLocation & {
  assetId: string;
  fileRecordId: string;
  trackUuid: string;
  kind: CloudMusicAssetKind;
  fileName: string;
  mimeType: string;
  fileSize: number;
  hash: string;
};

export type ExtractedCoverUploadInput = {
  uuid: string;
  data: Buffer;
  mimeType: CloudMusicCoverMimeType;
  provider?: StorageProvider;
};

function normalizeMimeType(value: string): string {
  return value.split(";", 1)[0].trim().toLowerCase();
}

function isCoverMimeType(value: string): value is CloudMusicCoverMimeType {
  return Object.prototype.hasOwnProperty.call(COVER_MIME_EXTENSIONS, value);
}

export function requireCloudMusicAssetExtension(kind: CloudMusicAssetKind, fileName: string): string {
  const ext = path.extname(fileName).toLowerCase();
  if (kind === "cover-uploaded") return COVER_EXTENSION_MIME_TYPES[ext] ? ext : ".img";
  if (!ASSET_ALLOWED_EXTENSIONS[kind].includes(ext)) {
    throw new Error(`网盘音乐 ${kind} 仅支持 ${ASSET_ALLOWED_EXTENSIONS[kind].join("、")}`);
  }
  return ext;
}

export function getCloudMusicLyricsFormat(fileName: string, stored?: string | null): CloudMusicLyricsFormat {
  const ext = path.extname(fileName).slice(1).toLowerCase();
  if (ext === "krc" || ext === "yrc") return ext;
  return stored === "txt" || ext === "txt" ? "txt" : "lrc";
}

function monthStamp(date = new Date()): string {
  return date.toISOString().slice(0, 7).replace("-", "");
}

export function buildCloudMusicAssetObjectKey(
  uuid: string,
  kind: CloudMusicAssetKind,
  fileName: string,
  date = new Date(),
): string {
  if (!uuid.trim() || /[\\/]/.test(uuid)) throw new Error("网盘音乐 UUID 不正确");
  const ext = requireCloudMusicAssetExtension(kind, fileName);
  const baseName: Record<CloudMusicAssetKind, string> = {
    audio: "audio",
    "cover-uploaded": "cover-uploaded",
    "cover-extracted": "cover-embedded",
    lyrics: "lyrics",
  };
  return `pisamusic/cloud-music/${monthStamp(date)}/${uuid}/${baseName[kind]}-${randomUUID()}${ext}`;
}

const AUDIO_EXTENSION_MIME_TYPES: Record<string, string> = {
  ".mp3": "audio/mpeg",
  ".flac": "audio/flac",
  ".m4a": "audio/mp4",
  ".mp4": "audio/mp4",
  ".aac": "audio/aac",
  ".ogg": "audio/ogg",
  ".opus": "audio/opus",
  ".wav": "audio/wav",
};

export function inferAssetMimeType(kind: CloudMusicAssetKind, fileName: string, declaredMime?: string): string {
  const normalized = declaredMime ? normalizeMimeType(declaredMime) : "";
  if (kind === "audio") {
    if (normalized && normalized.startsWith("audio/")) return normalized;
    const ext = path.extname(fileName).toLowerCase();
    return AUDIO_EXTENSION_MIME_TYPES[ext] || "audio/mpeg";
  }
  if (kind === "cover-uploaded" || kind === "cover-extracted") {
    if (normalized && isCoverMimeType(normalized)) return normalized;
    return COVER_EXTENSION_MIME_TYPES[path.extname(fileName).toLowerCase()] || "application/octet-stream";
  }
  if (kind === "lyrics") {
    if (getCloudMusicLyricsFormat(fileName) === "krc") return "application/octet-stream";
    return "text/plain";
  }
  return normalized || "application/octet-stream";
}

function validateAssetDeclaration(asset: CloudMusicReservedAsset): void {
  const maxSize = getCloudMusicAssetMaxSize(asset.kind);
  if (!Number.isSafeInteger(asset.fileSize) || asset.fileSize <= 0) throw new Error("网盘音乐资产声明大小不正确");
  if (asset.fileSize > maxSize) {
    const label = asset.kind === "audio" ? "音频" : asset.kind === "lyrics" ? "歌词" : "封面";
    throw new Error(`${label}文件超过大小限制`);
  }
  const ext = requireCloudMusicAssetExtension(asset.kind, asset.fileName);
  const mimeType = normalizeMimeType(asset.mimeType);
  if (!mimeType) throw new Error("网盘音乐资产 MIME 不能为空");
  if (asset.kind === "cover-extracted") return;
  const parts = asset.objectKey.split("/");
  const expectedBaseName: Record<Exclude<CloudMusicAssetKind, "cover-extracted">, string> = {
    audio: "audio",
    "cover-uploaded": "cover-uploaded",
    lyrics: "lyrics",
  };
  if (
    parts.length !== 5
    || parts[0] !== "pisamusic"
    || parts[1] !== "cloud-music"
    || !/^\d{4}(0[1-9]|1[0-2])$/.test(parts[2])
    || parts[3] !== asset.trackUuid
    || !(parts[4] === `${expectedBaseName[asset.kind]}${ext}` ||
      (parts[4]?.startsWith(expectedBaseName[asset.kind] + "-") && parts[4].endsWith(ext) && /^[a-f0-9-]{36}$/.test(parts[4].slice(expectedBaseName[asset.kind].length + 1, -ext.length))))
  ) throw new Error("网盘音乐资产 Key 与预登记信息不一致");
}

async function readVerifiedPendingAsset(uuid: string, asset: CloudMusicReservedAsset): Promise<CloudMusicReservedAsset> {
  if (uuid !== asset.trackUuid) throw new Error("网盘音乐资产不属于当前曲目");
  if (asset.state !== "pending" || asset.fileStatus !== "pending" || asset.deletedAt !== null) {
    throw new Error("只有 pending 资产可以签发上传凭证");
  }
  const track = (await readCloudMusicTrack(uuid));
  const registeredAsset = track?.assets.find((item) => item.id === asset.id && item.fileRecordId === asset.fileRecordId);
  if (!track || track.status !== "temp" || !registeredAsset || registeredAsset.state !== "pending") {
    throw new Error("只有 temp 曲目的 pending 资产可以签发上传凭证");
  }
  const file = (await readFileRecordById(asset.fileRecordId));
  if (
    !file
    || file.usageType !== "cloud-music"
    || file.status !== "pending"
    || file.deletedAt !== null
    || file.provider !== asset.provider
    || file.bucket !== asset.bucket
    || file.objectKey !== asset.objectKey
    || file.fileName !== asset.fileName
    || file.fileSize !== asset.fileSize
    || normalizeMimeType(file.mimeType) !== normalizeMimeType(asset.mimeType)
  ) {
    throw new Error("网盘音乐预登记文件信息不一致");
  }
  validateAssetDeclaration(asset);
  return asset;
}

export async function createCloudMusicAssetUploadToken(input: {
  uuid: string;
  asset: CloudMusicReservedAsset;
  owner: string;
}) {
  const asset = (await readVerifiedPendingAsset(input.uuid, input.asset));
  if (asset.kind === "cover-extracted") throw new Error("内嵌封面只能由服务端上传");
  return createStorageUpload({
    owner: input.owner, context: asset.fileRecordId, object: asset, fileSize: asset.fileSize,
    mimeType: normalizeMimeType(asset.mimeType),
  });
}

export async function statCloudMusicAsset(asset: CloudMusicReservedAsset) {
  await readVerifiedPendingAsset(asset.trackUuid, asset);
  const session = await readStorageUploadAt(asset.provider, asset.bucket, asset.objectKey);
  if (!session && asset.provider === "r2") throw new Error("R2 上传会话已失效");
  const stat = session ? (await verifyStorageUpload(session.id, session.owner, asset.fileRecordId)).stat : await statStorageObject(asset);
  if (stat.fileSize !== asset.fileSize) throw new Error("对象真实大小与预登记不一致");
  return stat;
}

export async function deleteCloudMusicAsset(asset: CloudMusicFileLocation): Promise<void> {
  await deleteStorageObject(asset);
}

export function createCloudMusicAssetUrl(
  asset: CloudMusicFileLocation,
  ttlSeconds: number = getCloudMusicAssetUrlTtlSeconds(),
): Promise<string> {
  return storageReadUrl(asset, ttlSeconds);
}

export function createCloudMusicAssetReadUrl(asset: CloudMusicFileLocation, ttlSeconds: number): Promise<string> {
  return storageReadUrl(asset, ttlSeconds, true);
}

export function assertPrivateCloudAudio(asset: CloudMusicFileLocation): void {
  if (isPublicStorageObject(asset)) throw new Error("音频对象必须位于私有空间");
}

export function detectCoverMimeType(data: Uint8Array): CloudMusicCoverMimeType | null {
  if (data.length >= 3 && data[0] === 0xff && data[1] === 0xd8 && data[2] === 0xff) return "image/jpeg";
  if (
    data.length >= 8
    && data[0] === 0x89 && data[1] === 0x50 && data[2] === 0x4e && data[3] === 0x47
    && data[4] === 0x0d && data[5] === 0x0a && data[6] === 0x1a && data[7] === 0x0a
  ) return "image/png";
  if (
    data.length >= 12
    && data[0] === 0x52 && data[1] === 0x49 && data[2] === 0x46 && data[3] === 0x46
    && data[8] === 0x57 && data[9] === 0x45 && data[10] === 0x42 && data[11] === 0x50
  ) return "image/webp";
  const header = Buffer.from(data.buffer, data.byteOffset, Math.min(data.byteLength, 32));
  const gifSignature = header.toString("latin1", 0, 6);
  if (header.length >= 13 && (gifSignature === "GIF87a" || gifSignature === "GIF89a")) return "image/gif";
  if (header.length >= 26 && header.toString("latin1", 0, 2) === "BM") {
    const pixelOffset = header.readUInt32LE(10);
    if (pixelOffset >= 26 && pixelOffset < data.byteLength) return "image/bmp";
  }
  if (header.length >= 16 && header.toString("latin1", 4, 8) === "ftyp") {
    const brand = header.toString("latin1", 8, 12);
    if (brand === "avif" || brand === "avis") return "image/avif";
  }
  return null;
}

export async function uploadExtractedCover(input: ExtractedCoverUploadInput): Promise<CloudMusicFileInfo> {
  const track = (await readCloudMusicTrack(input.uuid));
  if (!track || track.status !== "temp") throw new Error("只有 temp 曲目可以登记内嵌封面");
  const { mimeType } = input;
  const ext = COVER_MIME_EXTENSIONS[mimeType];
  const fileName = `cover-embedded${ext}`;
  const target = storageTarget(input.provider ?? "qiniu", "public");
  const reserved = (await reserveCloudMusicAsset({
    trackUuid: input.uuid,
    assetId: randomUUID(),
    fileRecordId: randomUUID(),
    kind: "cover-extracted",
    ...target,
    objectKey: buildCloudMusicAssetObjectKey(input.uuid, "cover-extracted", fileName),
    fileName,
    mimeType,
    fileSize: input.data.byteLength,
  }));
  const stat = await putStorageBuffer(reserved, mimeType, input.data);
  if (stat.fileSize !== reserved.fileSize) {
    throw new Error("内嵌封面上传大小与预登记不一致");
  }
  if (stat.mimeType !== mimeType && reserved.provider === "qiniu") await updateQiniuObjectMimeType(reserved.bucket, reserved.objectKey, mimeType, qiniuSpace(reserved));
  (await confirmCloudMusicAsset({
    fileRecordId: reserved.fileRecordId,
    hash: stat.hash,
    mimeType,
    fileSize: stat.fileSize,
  }));
  return {
    assetId: reserved.id,
    fileRecordId: reserved.fileRecordId,
    trackUuid: reserved.trackUuid,
    kind: reserved.kind,
    provider: reserved.provider,
    bucket: reserved.bucket,
    objectKey: reserved.objectKey,
    fileName: reserved.fileName,
    mimeType,
    fileSize: stat.fileSize,
    hash: stat.hash,
  };
}
