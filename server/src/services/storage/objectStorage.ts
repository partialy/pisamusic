import { configManager } from "../../config/configManager";
import { getAppDb } from "../../db/appDb";
import { protectStorageDelete } from "../../db/files/fileMigrationStore";
import { r2Bucket, storageEnv } from "../../config/storageEnvironment";
import {
  buildUrl, createFixedQiniuUploadToken, createPrivateQiniuDownloadUrlForBucket, deleteQiniuObject,
  statQiniuObjectInSpace, uploadQiniuBuffer, type QiniuSpace,
} from "../qiniuReleaseFiles";
import { deleteR2Object, putR2Buffer, r2IsPublic, r2PublicUrl, signR2Read, statR2Object } from "./r2Storage";
import { assertPisaObjectKey, readStorageProvider, type StorageClass, type StorageObject, type StorageProvider, type StorageVisibility } from "./types";

export function storageProvider(sizeClass: StorageClass): StorageProvider {
  const value = sizeClass === "large"
    ? configManager.get("storage.largeFileProvider", "qiniu")
    : configManager.get("storage.smallFileProvider", "qiniu");
  return readStorageProvider(value);
}

export function storageTarget(provider: StorageProvider, visibility: StorageVisibility) {
  if (provider === "r2") return { provider, bucket: r2Bucket(visibility) };
  const variable = visibility === "public" ? "QINIU_PUBLIC_IMAGE_BUCKET" : "QINIU_BUCKET";
  const bucket = storageEnv(variable);
  if (!bucket) throw new Error("缺少七牛配置 " + variable);
  if (bucket === storageEnv(visibility === "public" ? "QINIU_BUCKET" : "QINIU_PUBLIC_IMAGE_BUCKET")) {
    throw new Error("七牛公开桶和私有桶必须分开");
  }
  return { provider, bucket };
}

export function qiniuSpace(object: StorageObject): QiniuSpace {
  assertPisaObjectKey(object.objectKey);
  if (object.bucket && object.bucket === storageEnv("QINIU_PUBLIC_IMAGE_BUCKET")) return "public-image";
  if (object.bucket && object.bucket === storageEnv("QINIU_BUCKET")) return "release";
  throw new Error("七牛对象不属于已配置空间");
}

export function createObjectPostTicket(object: StorageObject, fileSize: number, mimeType: string) {
  return createFixedQiniuUploadToken({ bucket: object.bucket, key: object.objectKey, fileSize, mimeType }, qiniuSpace(object));
}

export function isPublicStorageObject(object: StorageObject): boolean {
  return object.provider === "r2" ? r2IsPublic(object) : qiniuSpace(object) === "public-image";
}

export function publicStorageUrl(object: StorageObject): string {
  if (object.provider === "r2") return r2PublicUrl(object);
  if (qiniuSpace(object) !== "public-image") throw new Error("私有对象没有公开地址");
  return buildUrl(object.objectKey, "public-image");
}

export async function storageReadUrl(object: StorageObject, ttlSeconds: number, preferOrigin = false): Promise<string> {
  if (isPublicStorageObject(object)) return publicStorageUrl(object);
  return object.provider === "r2"
    ? signR2Read(object, ttlSeconds)
    : createPrivateQiniuDownloadUrlForBucket(object.bucket, object.objectKey, ttlSeconds, preferOrigin);
}

export async function releaseStorageUrl(object: StorageObject): Promise<string> {
  return storageReadUrl(object, configManager.get("storage.releaseDownloadUrlTtlSeconds", 300));
}

export function statStorageObject(object: StorageObject) {
  return object.provider === "r2" ? statR2Object(object) :
    statQiniuObjectInSpace(qiniuSpace(object), object.bucket, object.objectKey);
}

export async function deleteStorageObject(object: StorageObject): Promise<void> {
  await getAppDb().transaction(async (tx) => {
    await protectStorageDelete(tx, object);
    await deleteStorageObjectAtLocation(object);
  });
}

export async function deleteStorageObjectAtLocation(object: StorageObject): Promise<void> {
  if (object.provider === "r2") return deleteR2Object(object);
  qiniuSpace(object);
  await deleteQiniuObject(object.bucket, object.objectKey);
}

export function putStorageBuffer(object: StorageObject, mimeType: string, data: Buffer) {
  return object.provider === "r2" ? putR2Buffer(object, mimeType, data) :
    uploadQiniuBuffer({ bucket: object.bucket, key: object.objectKey, mimeType, fileSize: data.length, data }, qiniuSpace(object));
}
