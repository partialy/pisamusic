import { fetchWithAuth, parseJson, uploadStorageFile } from "./client";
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

export type CompressionMimeType = "image/webp" | "image/jpeg";

export async function readCompressionSource(id: string, signal: AbortSignal): Promise<{
  image: Blob; version: string; maxBytes: number; maxEdge: number; mayHaveMultipleFrames: boolean;
}> {
  const response = await fetchWithAuth(base + imagePath(id) + "/source", { signal, cache: "no-store" });
  if (!response.ok) throw new Error((await parseJson<never>(response)).msg || "读取原图失败");
  const version = response.headers.get("X-Image-Source-Version");
  const maxBytes = Number(response.headers.get("X-Image-Target-Max-Bytes"));
  const maxEdge = Number(response.headers.get("X-Image-Target-Max-Edge"));
  if (!version || !Number.isSafeInteger(maxBytes) || maxBytes <= 0 || !Number.isSafeInteger(maxEdge) || maxEdge <= 0) {
    throw new Error("无法读取图片压缩配置");
  }
  return { image: await response.blob(), version, maxBytes, maxEdge,
    mayHaveMultipleFrames: response.headers.get("X-Image-Multiple-Frames") === "true" };
}

export async function uploadCompressedImage(
  id: string, version: string, file: File, onProgress?: (percent: number) => void, signal?: AbortSignal,
): Promise<string> {
  const ticket = await post<StorageUploadTicket>(imagePath(id) + "/upload-token",
    { version, fileSize: file.size, mimeType: file.type }, signal);
  if (!ticket.sessionId) throw new Error("上传会话不完整");
  await uploadStorageFile(file, ticket, onProgress, signal);
  return ticket.sessionId;
}

export const completeCompression = (id: string, version: string, sessionId: string) =>
  post<FileRecordInfo>(imagePath(id) + "/complete", { version, sessionId });
