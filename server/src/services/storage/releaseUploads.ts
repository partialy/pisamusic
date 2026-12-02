import { randomUUID } from "node:crypto";
import { createDesktopUpdateUploadRecord, createReleaseUploadRecord, readFileRecordById, type DesktopUpdateAssetType, type ReleasePlatform } from "../../db/configStore";
import { buildDesktopUpdateObjectKey, buildReleaseObjectKey } from "../qiniuReleaseFiles";
import { statStorageObject, storageProvider, storageTarget } from "./objectStorage";
import { createStorageUpload, verifyStorageUpload } from "./storageUploads";
import type { StorageProvider } from "./types";

type ReleaseDeclaration = { platform: ReleasePlatform; version?: string; fileName: string; fileSize: number; mimeType: string };
type DesktopDeclaration = Omit<ReleaseDeclaration, "platform" | "version"> & {
  version: string; platform: "win32"; arch: "x64"; fileType: DesktopUpdateAssetType;
};
type Completion = { bucket: string; key: string };

function androidContext(input: ReleaseDeclaration) {
  return JSON.stringify(["release", input.platform, input.fileName, input.fileSize]);
}

function desktopContext(input: DesktopDeclaration) {
  return JSON.stringify(["desktop-update", input.version, input.fileType, input.fileName, input.fileSize]);
}

export function prepareReleaseUpload(owner: string, input: ReleaseDeclaration) {
  return createStorageUpload({
    owner, context: androidContext(input), fileSize: input.fileSize, mimeType: input.mimeType,
    object: { ...storageTarget(storageProvider("large"), "public"), objectKey: buildReleaseObjectKey(input.platform, input.fileName) },
  });
}

export function prepareDesktopUpload(owner: string, input: DesktopDeclaration, provider: StorageProvider = storageProvider("large")) {
  return createStorageUpload({
    owner, context: desktopContext(input), fileSize: input.fileSize, mimeType: input.mimeType,
    object: { ...storageTarget(provider, "public"), objectKey: buildDesktopUpdateObjectKey(input) },
  });
}

export async function prepareDesktopUploadBatch(owner: string, inputs: DesktopDeclaration[], existingIds: string[] = []) {
  const existing = await Promise.all(existingIds.map(id => readFileRecordById(id)));
  const version = inputs[0]?.version;
  if (existing.some(file => !file || file.status !== "uploaded" || file.version !== version ||
      file.platform !== "win32/x64" || file.usageType !== "desktop-update")) throw new Error("续传资源不属于当前发布版本");
  const providers = new Set(existing.map(file => file?.provider));
  if (providers.size > 1) throw new Error("续传资源使用了不同存储供应商");
  const provider = existing[0]?.provider ?? storageProvider("large");
  return Promise.all(inputs.map(input => prepareDesktopUpload(owner, input, provider)));
}

async function verifiedReleaseObject(owner: string, sessionId: string, context: string, input: Completion & { fileSize: number }) {
  if (sessionId) {
    const { object, stat } = await verifyStorageUpload(sessionId, owner, context);
    if (input.bucket !== object.bucket || input.key !== object.objectKey) throw new Error("上传凭证与文件不匹配");
    return { ...object, hash: stat.hash, mimeType: stat.mimeType, fileSize: stat.fileSize };
  }
  const object = { ...storageTarget("qiniu", "private"), objectKey: input.key };
  if (object.bucket !== input.bucket) throw new Error("缺少有效的上传会话");
  const stat = await statStorageObject(object);
  if (stat.fileSize !== input.fileSize) throw new Error("文件实际大小与声明不一致");
  return { ...object, hash: stat.hash, mimeType: stat.mimeType, fileSize: stat.fileSize };
}

export async function completeReleaseUpload(owner: string, sessionId: string, input: ReleaseDeclaration & Completion) {
  const object = await verifiedReleaseObject(owner, sessionId, androidContext(input), input);
  return createReleaseUploadRecord({
    ...object, id: sessionId || randomUUID(), platform: input.platform, version: input.version, fileName: input.fileName,
  });
}

export async function completeDesktopUpload(owner: string, sessionId: string, input: DesktopDeclaration & Completion) {
  const object = await verifiedReleaseObject(owner, sessionId, desktopContext(input), input);
  return createDesktopUpdateUploadRecord({
    ...object, id: sessionId || randomUUID(), version: input.version, platform: input.platform, arch: input.arch,
    fileType: input.fileType, fileName: input.fileName,
  });
}
