import {
  fetchWithAuth,
  parseJson,
  uploadStorageFile,
  type UploadProgressHandler,
  type UploadTokenResponse,
} from "./client";
import type { DiscoverImageSlot, DiscoverNativeLayout } from "../types/discoverNative";

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetchWithAuth(`/api/admin/discover-layout${path}`, init);
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || body.data == null) {
    throw new Error(body.msg || `HTTP ${res.status}`);
  }
  return body.data;
}

export function fetchDiscoverNativeLayout(signal?: AbortSignal): Promise<DiscoverNativeLayout> {
  return request("", { signal });
}

export function saveDiscoverNativeLayout(
  payload: Omit<DiscoverNativeLayout, "updatedAt">,
): Promise<DiscoverNativeLayout> {
  return request("", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
}

export type UploadedDiscoverImage = {
  fileId: string;
  url: string;
  slot: DiscoverImageSlot;
  fileName: string;
  fileSize: number;
  mimeType: string;
};

export async function uploadDiscoverImage(
  file: File,
  slot: DiscoverImageSlot,
  onProgress?: UploadProgressHandler,
): Promise<UploadedDiscoverImage> {
  const token = await request<UploadTokenResponse & { slot?: DiscoverImageSlot }>("/image/upload-token", {
    method: "POST",
    body: JSON.stringify({
      slot,
      fileName: file.name,
      fileSize: file.size,
      mimeType: file.type,
    }),
  });
  const uploaded = await uploadStorageFile(file, token, onProgress);
  return request<UploadedDiscoverImage>("/image/complete", {
    method: "POST",
    body: JSON.stringify({
      key: uploaded.key || token.key,
      bucket: uploaded.bucket || token.bucket,
      sessionId: token.sessionId,
    }),
  });
}
