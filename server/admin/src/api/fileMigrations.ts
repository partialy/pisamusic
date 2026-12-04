import { fetchWithAuth, parseJson } from "./client";
import type { FileRecordInfo, PaginatedListData } from "../types/config";

export type MigrationProvider = FileRecordInfo["provider"];
export type MigrationState = "queued" | "copying" | "ready" | "failed" | "switched" | "rolled_back" |
  "source_delete_queued" | "source_deleting" | "source_deleted" | "cancelled" | "superseded";
export const VERIFIED_MIGRATION_STATES = new Set<MigrationState>([
  "ready", "switched", "source_delete_queued", "source_deleting", "source_deleted", "rolled_back", "superseded",
]);
export type MigrationAction = "rollback" | "delete-source";
export type MigrationItem = {
  fileId: string;
  groupId: string;
  fileName: string;
  fileSize: number;
  sourceProvider: MigrationProvider;
  sourceBucket: string;
  targetProvider: MigrationProvider;
  targetBucket: string;
  state: MigrationState;
  error: string;
  hasOldLink: boolean;
  sourceDeletedAt: number;
  sourceDeletedBy: string;
};
export type MigrationPreview = { items: MigrationItem[]; totalBytes: number };
export type FileMigrationJob = { id: string; requestedBy: string; createdAt: number; items: MigrationItem[] };
export type MigrationRequest = { ids: string[]; targetProvider: MigrationProvider };

async function request<T>(path: string, body?: object, signal?: AbortSignal) {
  const response = await fetchWithAuth(`/api/admin/files/migrations${path}`, {
    signal, ...(body && { method: "POST", body: JSON.stringify(body) }),
  });
  const payload = await parseJson<T>(response);
  if (!response.ok || !payload.success || !payload.data) throw new Error(payload.msg || "文件迁移请求失败");
  return payload.data;
}

export const previewFileMigration = (input: MigrationRequest) => request<MigrationPreview>("/preflight", input);
export const startFileMigration = (input: MigrationRequest) => request<FileMigrationJob>("", input);
export const listFileMigrations = (offset: number, limit: number, signal?: AbortSignal) =>
  request<PaginatedListData<FileMigrationJob>>(`?offset=${offset}&limit=${limit}`, undefined, signal);
export const getFileMigrationJob = (id: string, signal?: AbortSignal) =>
  request<FileMigrationJob>(`/${encodeURIComponent(id)}`, undefined, signal);
export const performMigrationAction = (jobId: string, action: MigrationAction, fileIds?: string[]) =>
  request<FileMigrationJob>(`/${encodeURIComponent(jobId)}/actions`, { action, confirm: true, fileIds });
