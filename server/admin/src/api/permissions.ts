import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
import type {
  AccessPolicyDefaults,
  AdminPermissionPoliciesPayload,
  AdminUserPermissionDetail,
  AdminUserPermissionRow,
  PermissionMode,
  PermissionModuleKey,
  PermissionStats,
  UserPermissionTargetKey,
  VipAccessPolicy,
} from "../types/permissions";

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

export async function fetchPermissionPolicies(): Promise<AdminPermissionPoliciesPayload> {
  const res = await fetchWithAuth("/api/admin/permissions/policies");
  return unwrap(res);
}

export async function savePermissionDefaults(
  payload: Pick<AccessPolicyDefaults, "core" | "modules">,
): Promise<AdminPermissionPoliciesPayload> {
  const res = await fetchWithAuth("/api/admin/permissions/defaults", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}

export async function savePermissionVip(
  payload: Omit<VipAccessPolicy, "schemaVersion" | "revision">,
): Promise<AdminPermissionPoliciesPayload> {
  const res = await fetchWithAuth("/api/admin/permissions/vip", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}

export async function fetchPermissionUsers(params: {
  keyword?: string;
  scope?: string;
  targetKey?: string;
  offset?: number;
  limit?: number;
}): Promise<PaginatedListData<AdminUserPermissionRow>> {
  const res = await fetchWithAuth(`/api/admin/permissions/users${buildQuery(params)}`);
  return unwrap(res);
}

export async function fetchPermissionUserDetail(userId: string): Promise<AdminUserPermissionDetail> {
  const res = await fetchWithAuth(`/api/admin/permissions/users/${encodeURIComponent(userId)}`);
  return unwrap(res);
}

export async function savePermissionUserBundle(
  userId: string,
  payload: {
    playMode: PermissionMode;
    downloadMode: PermissionMode;
    moduleModes: Partial<Record<PermissionModuleKey, PermissionMode>>;
    remark?: string;
  },
): Promise<AdminUserPermissionDetail> {
  const res = await fetchWithAuth(`/api/admin/permissions/users/${encodeURIComponent(userId)}`, {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}

export async function saveBatchPermissionTarget(payload: {
  userIds: string[];
  targetKey: UserPermissionTargetKey;
  mode: PermissionMode;
  remark?: string;
}): Promise<{ updatedCount: number; skippedIds: string[]; stats: PermissionStats }> {
  const res = await fetchWithAuth("/api/admin/permissions/users/batch", {
    method: "PUT",
    body: JSON.stringify(payload),
  });
  return unwrap(res);
}
