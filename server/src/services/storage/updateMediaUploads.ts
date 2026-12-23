import { randomUUID } from "node:crypto";
import { createFileRecord } from "../../db/files/fileRecordStore";
import { publicStorageUrl } from "./objectStorage";
import {
  preparePublicImageUpload,
  publicImageMimeType,
  readPublicImageInfo,
  verifyPublicImageUpload,
} from "./publicImages";

export type UpdateMediaKind = "icon" | "preview";

const ALLOWED_EXTS = new Set(["png", "jpg", "jpeg", "webp"]);
const MAX_ICON_BYTES = 2 * 1024 * 1024;
const MAX_PREVIEW_BYTES = 5 * 1024 * 1024;

function sanitizeExt(fileName: string): string {
  const dot = fileName.lastIndexOf(".");
  const ext = dot >= 0 ? fileName.slice(dot + 1).toLowerCase() : "";
  if (!ALLOWED_EXTS.has(ext)) {
    throw new Error("仅支持 PNG、JPG、JPEG、WebP 格式的图片");
  }
  return ext;
}

function validateMediaDeclaration(kind: UpdateMediaKind, fileName: string, fileSize: number): string {
  if (!fileName.trim()) throw new Error("图片文件名不能为空");
  const ext = sanitizeExt(fileName);
  const limit = kind === "icon" ? MAX_ICON_BYTES : MAX_PREVIEW_BYTES;
  if (!Number.isFinite(fileSize) || fileSize <= 0 || fileSize > limit) {
    throw new Error(kind === "icon" ? "应用图标大小需在 2MB 以内" : "预览截图大小需在 5MB 以内");
  }
  return ext;
}

function mediaContext(kind: UpdateMediaKind, fileName: string, fileSize: number): string {
  return JSON.stringify(["update-media", kind, fileName, fileSize]);
}

export function prepareUpdateMediaUpload(
  owner: string,
  input: { kind: UpdateMediaKind; fileName: string; fileSize: number; mimeType?: string },
) {
  const ext = validateMediaDeclaration(input.kind, input.fileName, input.fileSize);
  const datePart = new Date().toISOString().slice(0, 10).replace(/-/g, "");
  const objectKey = `pisamusic/update-media/${input.kind}/${datePart}/${randomUUID()}.${ext}`;
  const mimeType = publicImageMimeType(input.fileName, input.mimeType);
  return preparePublicImageUpload(
    owner,
    mediaContext(input.kind, input.fileName, input.fileSize),
    objectKey,
    input.fileSize,
    mimeType,
  );
}

export async function completeUpdateMediaUpload(
  owner: string,
  input: {
    sessionId?: string;
    kind: UpdateMediaKind;
    bucket: string;
    key: string;
    fileName: string;
    fileSize: number;
    mimeType?: string;
  },
) {
  validateMediaDeclaration(input.kind, input.fileName, input.fileSize);
  const prefix = `pisamusic/update-media/${input.kind}/`;
  if (!input.key.startsWith(prefix)) {
    throw new Error("图片对象键不匹配");
  }
  const verified = await verifyPublicImageUpload({
    owner,
    context: mediaContext(input.kind, input.fileName, input.fileSize),
    sessionId: input.sessionId,
    bucket: input.bucket,
    key: input.key,
    fileSize: input.fileSize,
  });
  const info = await readPublicImageInfo(verified.object, verified.stat.fileSize);
  const url = publicStorageUrl(verified.object);
  await createFileRecord({
    id: input.sessionId || randomUUID(),
    usageType: input.kind === "icon" ? "update-icon" : "update-preview",
    platform: "all",
    version: "",
    assetType: input.kind,
    provider: verified.object.provider,
    bucket: verified.object.bucket,
    objectKey: verified.object.objectKey,
    hash: verified.stat.hash,
    fileName: input.fileName,
    mimeType: info.mimeType,
    fileSize: verified.stat.fileSize,
    downloadUrl: url,
  });
  return {
    url,
    width: info.width,
    height: info.height,
    mimeType: info.mimeType,
    fileSize: verified.stat.fileSize,
  };
}
