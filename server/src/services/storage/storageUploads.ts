import { randomUUID } from "node:crypto";
import { isRetainedMigrationSource } from "../../db/files/fileMigrationStore";
import { readFileRecordByProviderKey } from "../../db/files/fileRecordStore";
import {
  activateStorageUpload, cancelStorageUpload, claimStorageCleanup, claimStorageVerification, extendStorageTicket,
  finishStorageVerification, insertStorageUpload, listExpiredStorageUploads, readStorageUpload, readStorageUploadAt,
  removeStorageUpload, type StorageUploadRow,
} from "../../db/storageUploadStore";
import { createObjectPostTicket, deleteStorageObject, isPublicStorageObject, publicStorageUrl, statStorageObject } from "./objectStorage";
import {
  abortR2Multipart, completeR2Multipart, R2_MULTIPART_THRESHOLD, R2_UPLOAD_TTL_SECONDS, r2MultipartPartSize,
  signR2Part, signR2Put, startR2Multipart,
} from "./r2Storage";
import { assertPisaObjectKey, readStorageProvider, type StorageObject, type StorageStat } from "./types";

const SESSION_DURATION = 24 * 60 * 60_000;
const VERIFY_LEASE = 10 * 60_000;
const POST_DURATION = 60 * 60_000;
const SHA256_CONTEXT_SUFFIX = /:sha256:([a-f0-9]{64})$/;

export function r2UploadContext(context: string, sha256: string) {
  return `${context}:sha256:${sha256}`;
}

export function r2UploadChecksum(context: string): string | undefined {
  return SHA256_CONTEXT_SUFFIX.exec(context)?.[1];
}

function storedObject(row: StorageUploadRow): StorageObject {
  return { provider: readStorageProvider(row.provider), bucket: row.bucket, objectKey: row.object_key };
}

export function uploadMimeType(value: string): string {
  const type = value.trim().toLowerCase();
  return /^[a-z0-9+.-]+\/[a-z0-9+.-]+$/.test(type) && type.length < 192 ? type : "application/octet-stream";
}

type UploadBase = {
  sessionId: string; provider: StorageObject["provider"]; bucket: string; key: string; expiresAt: number;
  uploadUrl: string; uploadToken: string; downloadUrl: string;
};
export type StorageUploadTicket = UploadBase & (
  { method: "POST" } | { method: "PUT"; headers: Record<string, string> } |
  { method: "MULTIPART"; partSize: number; partCount: number }
);

async function issueTicket(row: StorageUploadRow): Promise<StorageUploadTicket> {
  const object = storedObject(row);
  const expiresAt = Date.now() + (row.provider === "qiniu" ? POST_DURATION : R2_UPLOAD_TTL_SECONDS * 1000) + 1_000;
  if (!(await extendStorageTicket(row.id, expiresAt)).affectedRows) throw new Error("上传会话不可续签，请重新选择文件");
  const base = {
    sessionId: row.id, provider: object.provider, bucket: object.bucket, key: object.objectKey, expiresAt,
    uploadUrl: "", uploadToken: "", downloadUrl: isPublicStorageObject(object) ? publicStorageUrl(object) : "",
  };
  if (object.provider === "qiniu") return { ...base, ...createObjectPostTicket(object, Number(row.file_size), row.mime_type), method: "POST" };
  if (row.upload_id) return { ...base, method: "MULTIPART", partSize: Number(row.part_size), partCount: Math.ceil(Number(row.file_size) / Number(row.part_size)) };
  const sha256 = r2UploadChecksum(row.context_key);
  return { ...base, ...await signR2Put(object, row.mime_type, sha256 && Buffer.from(sha256, "hex").toString("base64")), method: "PUT" };
}

export async function createStorageUpload(input: {
  owner: string; context: string; object: StorageObject; fileSize: number; mimeType: string; multipart?: boolean; sha256?: string;
}): Promise<StorageUploadTicket> {
  const { object } = input;
  assertPisaObjectKey(object.objectKey);
  if (!Number.isSafeInteger(input.fileSize) || input.fileSize <= 0 ||
      (object.provider === "r2" && input.fileSize > 5 * 1024 ** 4)) throw new Error("上传文件大小无效");
  const mime = uploadMimeType(input.mimeType);
  if (input.sha256 && (object.provider !== "r2" || input.multipart !== false || !/^[a-f0-9]{64}$/.test(input.sha256))) {
    throw new Error("上传摘要仅用于 R2 单次直传");
  }
  const context = input.sha256 ? r2UploadContext(input.context, input.sha256) : input.context;
  const existing = await readStorageUploadAt(object.provider, object.bucket, object.objectKey);
  if (existing) {
    if (existing.owner !== input.owner || existing.context_key !== context ||
      Number(existing.file_size) !== input.fileSize || existing.mime_type !== mime) throw new Error("上传会话归属不匹配");
    return issueTicket(existing);
  }
  const now = Date.now();
  const useParts = object.provider === "r2" && input.multipart !== false && input.fileSize >= R2_MULTIPART_THRESHOLD;
  const row: StorageUploadRow = {
    id: randomUUID(), owner: input.owner, context_key: context, provider: object.provider, bucket: object.bucket,
    object_key: object.objectKey, mime_type: mime, file_size: input.fileSize, upload_id: null,
    part_size: useParts ? r2MultipartPartSize(input.fileSize) : 0,
    state: "initializing", expires_at: now + SESSION_DURATION, ticket_expires_at: now, lease_until: now + VERIFY_LEASE,
    hash: null, object_mime: null,
  };
  await insertStorageUpload(row);
  try {
    row.upload_id = useParts ? await startR2Multipart(object, mime) : null;
    if (!(await activateStorageUpload(row.id, row.upload_id)).affectedRows) throw new Error("上传会话已取消");
    return await issueTicket(row);
  } catch (error) {
    if (row.upload_id) await abortR2Multipart(object, row.upload_id).catch(() => undefined);
    await cancelStorageUpload(row.id, Date.now()).catch(() => undefined);
    throw error;
  }
}

async function requireOwnedSession(id: string, owner: string): Promise<StorageUploadRow> {
  const row = await readStorageUpload(id);
  if (!row || row.owner !== owner || Number(row.expires_at) <= Date.now()) throw new Error("上传会话不存在或已过期");
  return row;
}

export async function renewStorageUpload(id: string, owner: string) {
  return issueTicket(await requireOwnedSession(id, owner));
}

export async function storageUploadParts(id: string, owner: string, partNumbers: unknown) {
  const row = await requireOwnedSession(id, owner);
  const count = Math.ceil(Number(row.file_size) / Number(row.part_size));
  if (!row.upload_id || !Array.isArray(partNumbers) || !partNumbers.length || partNumbers.length > 12 ||
    partNumbers.some(part => !Number.isInteger(part) || part < 1 || part > count) ||
    new Set(partNumbers).size !== partNumbers.length) throw new Error("分片编号不合法");
  const expiresAt = Date.now() + R2_UPLOAD_TTL_SECONDS * 1000 + 1_000;
  if (!(await extendStorageTicket(row.id, expiresAt)).affectedRows) throw new Error("上传会话不可续签");
  const object = storedObject(row);
  return Promise.all(partNumbers.map(async (partNumber: number) =>
    ({ partNumber, uploadUrl: await signR2Part(object, row.upload_id!, partNumber), expiresAt })));
}

export async function abortStorageUpload(id: string, owner: string): Promise<void> {
  const row = await readStorageUpload(id);
  if (!row || row.owner !== owner) throw new Error("上传会话不存在");
  if (row.state === "cancelled") return;
  if (!(await cancelStorageUpload(id, Date.now())).affectedRows) throw new Error("上传已进入确认阶段");
  if (row.upload_id) await abortR2Multipart(storedObject(row), row.upload_id);
}

export async function verifyStorageUpload(id: string, owner: string, context: string): Promise<{ object: StorageObject; stat: StorageStat }> {
  const row = await requireOwnedSession(id, owner);
  if (row.context_key !== context) throw new Error("上传对象与当前业务不匹配");
  const object = storedObject(row);
  if (row.state === "verified" && row.hash && row.object_mime) return {
    object, stat: { bucket: row.bucket, key: row.object_key, hash: row.hash, mimeType: row.object_mime, fileSize: Number(row.file_size) },
  };
  const now = Date.now();
  const lease = now + VERIFY_LEASE;
  if (!(await claimStorageVerification(id, now, lease)).affectedRows) throw new Error("上传正在确认或已取消");
  try {
    if (row.upload_id) await completeR2Multipart(object, row.upload_id, Number(row.file_size), Number(row.part_size));
    const stat = await statStorageObject(object);
    if (stat.fileSize !== Number(row.file_size)) throw new Error("对象实际大小与声明不一致");
    if (object.provider === "r2" && uploadMimeType(stat.mimeType) !== row.mime_type) throw new Error("对象类型与声明不一致");
    if (!(await finishStorageVerification(id, lease, stat)).affectedRows) throw new Error("上传确认已超时");
    return { object, stat };
  } catch (error) {
    await finishStorageVerification(id, lease).catch(() => undefined);
    throw error;
  }
}

export async function cleanupExpiredStorageUploads(): Promise<void> {
  const now = Date.now();
  for (const row of await listExpiredStorageUploads(now)) {
    const lease = Date.now() + VERIFY_LEASE;
    if (!(await claimStorageCleanup(row.id, now, lease)).affectedRows) continue;
    const object = storedObject(row);
    try {
      const file = await readFileRecordByProviderKey(object.provider, object.bucket, object.objectKey);
      if (file?.status !== "uploaded" && !await isRetainedMigrationSource(object)) {
        if (row.upload_id) await abortR2Multipart(object, row.upload_id);
        await deleteStorageObject(object);
      }
      await removeStorageUpload(row.id, lease);
    } catch {
      console.warn("[storage] 上传回收失败，会话 " + row.id);
    }
  }
}
