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

class LyricFontRequestError extends Error {
  constructor(message: string, readonly status: number) { super(message); }
}

async function request<T>(path: string, method = "GET", body?: unknown, signal?: AbortSignal): Promise<T> {
  const response = await fetchWithAuth(prefix + path, {
    method,
    signal,
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  const json = await parseJson<T>(response).catch(() => null);
  if (!response.ok || !json?.success || json.data == null) {
    throw new LyricFontRequestError(json?.msg || `歌词字体请求失败（HTTP ${response.status}）`, response.status);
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
  const digest = await crypto.subtle.digest("SHA-256", await file.arrayBuffer());
  const sha256 = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, "0")).join("");
  const ticket = await request<UploadTokenResponse>("/upload-token", "POST", {
    fileName: normalized.name,
    fileSize: normalized.size,
    variant,
    sha256,
  });
  await uploadStorageFile(normalized, ticket, onProgress);
  if (!ticket.sessionId) {
    throw new Error("上传会话创建失败，请重试");
  }
  return ticket.sessionId;
}

export type LyricFontSaveRequest = {
  submissionId: string;
  editingId?: string;
  payload: CreateLyricFontPayload | UpdateLyricFontPayload;
};

type FontSaveStatus = { status: "saved"; fontId: string } | { status: "unconfirmed" };

async function checkLyricFontSave(submissionId: string): Promise<boolean> {
  const result = await request<FontSaveStatus>("/submissions/" + encodeURIComponent(submissionId), "GET", undefined, AbortSignal.timeout(5000));
  return result.status === "saved";
}

export async function saveLyricFont(submission: LyricFontSaveRequest, retry: boolean, onConfirming: () => void): Promise<boolean> {
  const { submissionId, editingId, payload } = submission;
  if (retry) {
    onConfirming();
    if (await checkLyricFontSave(submissionId).catch(() => false)) return true;
  }
  try {
    await request(editingId ? "/" + encodeURIComponent(editingId) : "", editingId ? "PATCH" : "POST",
      { ...payload, submissionId }, AbortSignal.timeout(35_000));
    return true;
  } catch (error) {
    if (error instanceof LyricFontRequestError && error.status >= 400 && error.status < 500 && error.status !== 408) throw error;
    onConfirming();
    for (const delay of [0, 1000, 2000, 3000]) {
      if (delay > 0) await new Promise(resolve => setTimeout(resolve, delay));
      if (await checkLyricFontSave(submissionId).catch(() => false)) return true;
    }
    return false;
  }
}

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
