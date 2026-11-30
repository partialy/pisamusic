import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
export type CredentialSource = "kg" | "wy" | "qq";
export type CredentialSettings = { kgMode: "round-robin" | "priority"; wyMode: "round-robin" | "priority"; qqMode: "round-robin" | "priority"; wyOs: string; wyAppver: string };
export interface CredentialRow {
  id: string; source: CredentialSource; name: string; enabled: number; status: string; priority: number; revision: number;
  request_count: number; success_count: number; failure_count: number; last_refresh_at: number | null; last_used_at: number | null;
}
const base = "/api/admin/music-credentials";
async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetchWithAuth(base + path, init);
  const result = await parseJson<T>(response);
  if (!response.ok || !result.success || result.data == null) throw new Error(result.msg || "音源凭据操作失败");
  return result.data;
}
export const getCredentials = (source: CredentialSource, offset: number, limit: number, signal?: AbortSignal) =>
  request<PaginatedListData<CredentialRow>>("?source=" + source + "&offset=" + offset + "&limit=" + limit, { signal });
export const getCredentialSettings = (signal?: AbortSignal) => request<CredentialSettings>("/settings", { signal });
export const saveCredentialSettings = (body: CredentialSettings) => request<CredentialSettings>("/settings", { method: "PUT", body: JSON.stringify(body) });
export const createCredential = (body: unknown) => request<CredentialRow>("", { method: "POST", body: JSON.stringify(body) });
export const updateCredential = (id: string, body: unknown) => request<CredentialRow>("/" + encodeURIComponent(id), { method: "PATCH", body: JSON.stringify(body) });
export const refreshCredential = (id: string) => request<{success: boolean; reason: string}>("/" + encodeURIComponent(id) + "/refresh", { method: "POST" });
export const replaceCredentialCookie = (id: string, body: unknown) => request<CredentialRow>("/" + encodeURIComponent(id) + "/cookie", { method: "PUT", body: JSON.stringify(body) });
