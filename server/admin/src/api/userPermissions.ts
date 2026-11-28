import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
import type {
  AdminUserPermissionItem,
  BatchUpdateUserPermissionsResult,
  DownloadPermissionMode,
  UserPermissionGlobalSummary,
} from "../types/userPermissions";

function buildQuery(params: Record<string, string | number | undefined>): string {
  const sp = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== "") sp.set(k, String(v));
  }
  const str = sp.toString();
  return str ? `?${str}` : "";
}

async function unwrap<T>(res: Response): Promise<T> {
  const body = await parseJson<T>(res);
  if (!res.ok || !body.success || body.data == null) {
    throw new Error(body.msg || `HTTP ${res.status}`);
  }
  return body.data;
}

export async function fetchUserPermissionsGlobal(): Promise<UserPermissionGlobalSummary> {
  const res = await fetchWithAuth("/api/admin/user-permissions/global");
  return unwrap(res);
}

export async function saveUserPermissionsGlobal(
  downloadDefaultEnabled: boolean,
): Promise<UserPermissionGlobalSummary> {
  const res = await fetchWithAuth("/api/admin/user-permissions/global", {
    method: "PUT",
    body: JSON.stringify({ downloadDefaultEnabled }),
  });
  return unwrap(res);
}

export async function fetchAdminUserPermissions(params: {
  keyword?: string;
  mode?: string;
  effective?: string;
  offset?: number;
  limit?: number;
}): Promise<PaginatedListData<AdminUserPermissionItem>> {
  const res = await fetchWithAuth(`/api/admin/user-permissions/users${buildQuery(params)}`);
  return unwrap(res);
}

export async function saveUserDownloadPermission(
  userId: string,
  payload: { downloadMode: DownloadPermissionMode; remark?: string },
): Promise<UserPermissionGlobalSummary> {
  const res = await fetchWithAuth(`/api/admin/user-permissions/users/${encodeURIComponent(userId)}`, {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}

export async function saveBatchUserDownloadPermissions(payload: {
  userIds: string[];
  downloadMode: DownloadPermissionMode;
  remark?: string;
}): Promise<BatchUpdateUserPermissionsResult> {
  const res = await fetchWithAuth("/api/admin/user-permissions/users/batch", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}
