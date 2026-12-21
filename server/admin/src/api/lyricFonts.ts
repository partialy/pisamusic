import { fetchWithAuth, parseJson, uploadStorageFile, type UploadTokenResponse } from "./client";
import type { PaginatedListData } from "../types/config";

export const MAX_LYRIC_FONT_BYTES = 25 * 1024 * 1024;
export type LyricFontVariant = "regular" | "bold";

export type LyricFontRow = {
  id: string;
  name: string;
  author: string;
  license: string;
  description: string;
  preview_text: string;
  regular_file_id: string;
  regular_sha256: string;
  regular_size_bytes: number;
  regular_format: string;
  bold_file_id: string;
  bold_sha256: string;
  bold_size_bytes: number;
  bold_format: string;
  enabled: number;
  sort_order: number;
  created_at: number;
  updated_at: number;
  regularPreviewUrl: string | null;
  boldPreviewUrl: string | null;
};

export type CreateLyricFontPayload = {
  id?: string;
  name: string;
  author?: string;
  license?: string;
  description?: string;
  previewText?: string;
  sortOrder?: number;
  enabled?: boolean;
  regularSessionId: string;
  boldSessionId?: string;
};

export type UpdateLyricFontPayload = {
  name?: string;
  author?: string;
  license?: string;
  description?: string;
  previewText?: string;
  sortOrder?: number;
  enabled?: boolean;
  regularSessionId?: string;
  boldSessionId?: string;
  clearBold?: boolean;
};

const prefix = "/api/admin/lyric-fonts";

async function request<T>(path: string, method = "GET", body?: unknown): Promise<T> {
  const response = await fetchWithAuth(prefix + path, {
    method,
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const json = await parseJson<T>(response);
  if (!response.ok || !json.success || json.data === null || json.data === undefined) {
    throw new Error(json.msg || "歌词字体操作失败");
  }
  return json.data;
}

export function listLyricFonts(offset = 0, limit = 20, keyword = "", enabled?: "true" | "false") {
  const params = new URLSearchParams({ offset: String(offset), limit: String(limit) });
  if (keyword.trim()) params.set("keyword", keyword.trim());
  if (enabled) params.set("enabled", enabled);
  return request<PaginatedListData<LyricFontRow>>("?" + params.toString());
}

export async function uploadLyricFontFile(
  file: File,
  variant: LyricFontVariant,
  onProgress: (progress: number) => void
): Promise<string> {
  const lower = file.name.toLowerCase();
  const isOtf = lower.endsWith(".otf");
  const isTtf = lower.endsWith(".ttf");
  if ((!isTtf && !isOtf) || file.size <= 0 || file.size > MAX_LYRIC_FONT_BYTES) {
    throw new Error("请选择不超过 25 MiB 的 .ttf 或 .otf 字体文件");
  }
  const mime = isOtf ? "font/otf" : "font/ttf";
  const normalized = new File([file], file.name, { type: mime });
  const ticket = await request<UploadTokenResponse>("/upload-token", "POST", {
    fileName: normalized.name,
    fileSize: normalized.size,
    variant,
  });
  await uploadStorageFile(normalized, ticket, onProgress);
  if (!ticket.sessionId) {
    throw new Error("上传会话创建失败，请重试");
  }
  return ticket.sessionId;
}

export const createLyricFont = (payload: CreateLyricFontPayload) =>
  request<LyricFontRow>("", "POST", payload);

export const updateLyricFont = (id: string, payload: UpdateLyricFontPayload) =>
  request<LyricFontRow>("/" + encodeURIComponent(id), "PATCH", payload);

export const publishLyricFont = (id: string, enabled: boolean) =>
  request<LyricFontRow>("/" + encodeURIComponent(id) + "/publish", "PATCH", { enabled });

export const deleteLyricFont = (id: string) =>
  request<{ deleted: boolean }>("/" + encodeURIComponent(id), "DELETE");

export async function fetchAdminFontBuffer(previewUrl: string): Promise<ArrayBuffer> {
  const response = await fetchWithAuth(previewUrl, { method: "GET" });
  if (!response.ok) {
    throw new Error("读取字体预览失败（HTTP " + response.status + "）");
  }
  return response.arrayBuffer();
}
