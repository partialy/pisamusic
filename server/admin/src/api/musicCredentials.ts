import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
export type CredentialSource = "kg" | "wy" | "qq" | "migu" | "fivesing" | "qianqian";
export type CredentialSettings = {
  kgMode: "round-robin" | "priority";
  wyMode: "round-robin" | "priority";
  qqMode: "round-robin" | "priority";
  miguMode: "round-robin" | "priority";
  fivesingMode: "round-robin" | "priority";
  qianqianMode: "round-robin" | "priority";
  wyOs: string;
  wyAppver: string;
};
export interface CredentialRow {
  id: string; source: CredentialSource; name: string; enabled: number; status: string; priority: number; revision: number;
  request_count: number; success_count: number; failure_count: number; last_refresh_at: number | null; last_used_at: number | null;
  submitted_by_user_id?: string | null;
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
export const deleteCredential = (id: string) => request<{ deleted: boolean }>("/" + encodeURIComponent(id), { method: "DELETE" });
export const refreshCredential = (id: string) => request<RefreshTicket>("/" + encodeURIComponent(id) + "/refresh", { method: "POST" });
export const replaceCredentialCookie = (id: string, body: unknown) => request<CredentialRow>("/" + encodeURIComponent(id) + "/cookie", { method: "PUT", body: JSON.stringify(body) });

export type CredentialDiagnosticMode = "login" | "profile";
export interface CredentialDiagnosticResult {
  mode: CredentialDiagnosticMode;
  status: "valid" | "expired" | "invalid" | "partial" | "unavailable";
  message: string;
  checkedAt: number;
  httpStatus?: number;
  profile?: { accountId: string; nickname: string | null; avatarUrl: string | null; isVip: boolean | null };
}
export const getCredentialDiagnostic = (id: string, signal?: AbortSignal) =>
  request<{ lastResult: CredentialDiagnosticResult | null }>("/" + encodeURIComponent(id) + "/diagnostic", { signal });
export const runCredentialDiagnostic = (id: string, mode: CredentialDiagnosticMode, signal?: AbortSignal) =>
  request<CredentialDiagnosticResult>("/" + encodeURIComponent(id) + "/diagnostic", { method: "POST", body: JSON.stringify({ mode }), signal });
export interface CredentialDiagnosticStep { path: string; response: RefreshRawResponse | null; error?: string }
export const getCredentialDiagnosticResponse = (id: string, checkedAt: number, signal?: AbortSignal) =>
  request<{ steps: CredentialDiagnosticStep[] }>("/" + encodeURIComponent(id) + "/diagnostic/response?checkedAt=" + checkedAt, { signal, cache: "no-store" });

export interface RefreshRun {
  id: string; task_id: string; started_at: number; finished_at: number | null;
  outcome: string; reason: string | null; hasResponse: boolean;
}
export interface RefreshTicket { success: boolean; reason: string; taskId?: string; taskRevision?: number; runId?: string | null }
export interface RefreshRawResponse { status: number; headers: Record<string,string>; setCookies: string[]; body: string; truncated: boolean }
export const getCredentialCookie = (id: string, signal?: AbortSignal) => request<{cookie: string}>("/" + encodeURIComponent(id) + "/cookie", {signal, cache:"no-store"});
export const getRefreshHistory = (id: string, offset: number, limit: number, signal?: AbortSignal) =>
  request<PaginatedListData<RefreshRun>>("/" + encodeURIComponent(id) + "/refresh-history?offset=" + offset + "&limit=" + limit, {signal});
export const getRefreshStatus = (id: string, ticket: RefreshTicket, signal?: AbortSignal) => {
  const query = new URLSearchParams({taskId: ticket.taskId ?? "", taskRevision: String(ticket.taskRevision ?? 0)});
  if (ticket.runId) query.set("runId", ticket.runId);
  return request<{status: string; run: RefreshRun | null}>("/" + encodeURIComponent(id) + "/refresh-status?" + query, {signal});
};
export const getRefreshResponse = (id: string, runId: string, signal?: AbortSignal) =>
  request<RefreshRawResponse>("/" + encodeURIComponent(id) + "/refresh-history/" + encodeURIComponent(runId) + "/response", {signal, cache:"no-store"});
