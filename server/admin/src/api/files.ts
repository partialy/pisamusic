import { fetchWithAuth, parseJson } from "./client";
import type { FileRecordInfo } from "../types/config";
import type { StorageUploadTicket } from "../utils/storageUpload";

const base = "/api/admin/files";

async function post<T>(path: string, body: object, signal?: AbortSignal): Promise<T> {
  const response = await fetchWithAuth(base + path, { method: "POST", body: JSON.stringify(body), signal });
  const result = await parseJson<T>(response);
  if (!response.ok || !result.success || result.data == null) throw new Error(result.msg || "文件操作失败");
  return result.data;
}

export type BatchDeleteItem = {
  id: string; fileName: string; fileSize: number; reason?: string;
  status: "ready" | "blocked" | "missing" | "already-deleted" | "deleted" | "pending" | "failed";
};

export const previewBatchFileDeletion = (ids: string[], signal?: AbortSignal) =>
  post<{ items: BatchDeleteItem[] }>("/batch-delete/preview", { ids }, signal);
export const deleteFiles = (ids: string[]) => post<{ items: BatchDeleteItem[] }>("/batch-delete", { ids, confirm: true });

const imagePath = (id: string) => "/" + encodeURIComponent(id) + "/compression";

export async function readCompressionSource(id: string, signal: AbortSignal): Promise<{
  image: Blob; version: string; mimeType: "image/jpeg" | "image/webp"; maxBytes: number;
}> {
  const response = await fetchWithAuth(base + imagePath(id) + "/source", { signal, cache: "no-store" });
  if (!response.ok) throw new Error((await parseJson<never>(response)).msg || "读取原图失败");
  const version = response.headers.get("X-Image-Source-Version");
  const mimeType = response.headers.get("X-Image-Target-Type");
  const maxBytes = Number(response.headers.get("X-Image-Target-Max-Bytes"));
  if (!version || (mimeType !== "image/jpeg" && mimeType !== "image/webp") || !Number.isSafeInteger(maxBytes) || maxBytes <= 0) {
    throw new Error("无法读取图片压缩配置");
  }
  return { image: await response.blob(), version, mimeType, maxBytes };
}

export const prepareCompressionUpload = (id: string, version: string, file: File) =>
  post<StorageUploadTicket>(imagePath(id) + "/upload-token", { version, fileSize: file.size, mimeType: file.type });
export const completeCompression = (id: string, version: string, sessionId: string) =>
  post<FileRecordInfo>(imagePath(id) + "/complete", { version, sessionId });
