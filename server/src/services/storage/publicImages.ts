import { imageSize } from "image-size";
import { readStorageUploadAt } from "../../db/storageUploadStore";
import type { StorageObject } from "./types";
import { publicStorageUrl, storageProvider, storageReadUrl, storageTarget, statStorageObject } from "./objectStorage";
import { createStorageUpload, verifyStorageUpload } from "./storageUploads";

export function preparePublicImageUpload(owner: string, context: string, objectKey: string, fileSize: number, mimeType: string) {
  return createStorageUpload({
    owner, context, object: { ...storageTarget(storageProvider("small"), "public"), objectKey },
    fileSize, mimeType, multipart: false,
  });
}

export async function verifyPublicImageUpload(input: {
  owner: string; context: string; sessionId?: string; bucket: string; key: string; fileSize: number;
}) {
  const sessionId = input.sessionId || (await readStorageUploadAt("r2", input.bucket, input.key))?.id ||
    (await readStorageUploadAt("qiniu", input.bucket, input.key))?.id;
  const verified = sessionId
    ? await verifyStorageUpload(sessionId, input.owner, input.context)
    : await verifyLegacyQiniuImage(input);
  if (verified.object.bucket !== input.bucket || verified.object.objectKey !== input.key ||
      verified.stat.fileSize !== input.fileSize) throw new Error("图片与上传记录不匹配");
  return verified;
}

async function verifyLegacyQiniuImage(input: { bucket: string; key: string }) {
  const object = { ...storageTarget("qiniu", "public"), objectKey: input.key };
  if (object.bucket !== input.bucket) throw new Error("图片存储桶不匹配");
  return { object, stat: await statStorageObject(object) };
}

export function publicImageMimeType(fileName: string, mimeType?: string): string {
  if (mimeType?.trim()) return mimeType.trim().toLowerCase();
  const extension = fileName.slice(fileName.lastIndexOf(".") + 1).toLowerCase();
  return "image/" + (extension === "jpg" ? "jpeg" : extension);
}

export function readImageInfo(data: Uint8Array) {
  const info = imageSize(data);
  const format = info.type === "jpg" ? "jpeg" : info.type;
  if (!format || !info.width || !info.height) throw new Error("无法识别图片内容");
  return { width: info.width, height: info.height, format, mimeType: "image/" + format };
}

export async function readPublicObjectBytes(object: StorageObject, expectedSize: number) {
  return readImageBytes(publicStorageUrl(object), expectedSize);
}

export async function readStoredImageBytes(object: StorageObject, expectedSize: number) {
  const url = await storageReadUrl(object, 60, true);
  if (new URL(url).protocol !== "https:") throw new Error("图片存储需要 HTTPS");
  return readImageBytes(url, expectedSize);
}

async function readImageBytes(url: string, expectedSize: number) {
  const response = await fetch(url, { redirect: "error", signal: AbortSignal.timeout(15_000) });
  if (!response.ok || !response.body) throw new Error("读取图片失败");
  const reader = response.body.getReader();
  const data = Buffer.alloc(expectedSize);
  let received = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (received + value.length > expectedSize) throw new Error("图片实际大小与声明不一致");
      data.set(value, received);
      received += value.length;
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }
  if (received !== expectedSize) throw new Error("图片实际大小与声明不一致");
  return data;
}

export async function readPublicImageInfo(object: StorageObject, expectedSize: number) {
  return readImageInfo(await readPublicObjectBytes(object, expectedSize));
}
