import { fetchWithAuth, parseJson } from "./client";
import type {
  ClientLogAuditPage,
  ClientLogBatchPage,
  ClientLogEventItem,
  ClientLogEventPage,
  ClientLogOverview,
  ClientLoggingPolicy,
  ClientLoggingPolicyHistoryItem,
} from "../types/clientLogs";

async function unwrap<T>(res: Response, fallbackMsg: string): Promise<T> {
  const payload = await parseJson<T>(res);
  if (!payload.success || payload.data === undefined || payload.data === null) {
    throw new Error(payload.msg || fallbackMsg);
  }
  return payload.data;
}

export async function fetchClientLogOverview(rangeDays: 1 | 7 | 30): Promise<ClientLogOverview> {
  const res = await fetchWithAuth(`/api/admin/client-logs/overview?rangeDays=${rangeDays}`);
  return unwrap<ClientLogOverview>(res, "加载日志概览失败");
}

export async function fetchClientLogEvents(params: {
  category?: string;
  level?: string;
  platform?: string;
  deviceId?: string;
  appVersion?: string;
  traceId?: string;
  keyword?: string;
  startTime?: number;
  endTime?: number;
  offset: number;
  limit: number;
}): Promise<ClientLogEventPage> {
  const qs = new URLSearchParams();
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== "") qs.set(k, String(v));
  });
  const res = await fetchWithAuth(`/api/admin/client-logs/events?${qs.toString()}`);
  return unwrap<ClientLogEventPage>(res, "查询诊断日志失败");
}

export async function fetchClientLogTrace(traceId: string): Promise<ClientLogEventItem[]> {
  const res = await fetchWithAuth(`/api/admin/client-logs/traces/${encodeURIComponent(traceId)}`);
  const data = await unwrap<{ list: ClientLogEventItem[] }>(res, "查询链路失败");
  return data.list;
}

export async function fetchClientLogBatches(params: {
  platform?: string;
  deviceId?: string;
  triggerMode?: string;
  offset: number;
  limit: number;
}): Promise<ClientLogBatchPage> {
  const qs = new URLSearchParams();
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== "") qs.set(k, String(v));
  });
  const res = await fetchWithAuth(`/api/admin/client-logs/batches?${qs.toString()}`);
  return unwrap<ClientLogBatchPage>(res, "查询上报记录失败");
}

export async function exportClientLogsJson(params: {
  category?: string;
  level?: string;
  traceId?: string;
}): Promise<{ exportedAt: number; count: number; list: ClientLogEventItem[] }> {
  const qs = new URLSearchParams();
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== "") qs.set(k, String(v));
  });
  const res = await fetchWithAuth(`/api/admin/client-logs/export?${qs.toString()}`);
  return unwrap(res, "导出失败");
}

export async function previewClientLogCleanup(params: { category?: string; olderThanDays: number }): Promise<{ count: number }> {
  const res = await fetchWithAuth("/api/admin/client-logs/cleanup/preview", {
    method: "POST",
    body: JSON.stringify(params),
  });
  return unwrap(res, "预览清理失败");
}

export async function executeClientLogCleanup(params: { category?: string; olderThanDays: number }): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth("/api/admin/client-logs/cleanup/execute", {
    method: "POST",
    body: JSON.stringify(params),
  });
  return unwrap(res, "执行清理失败");
}

export async function deleteClientLogEvent(id: string): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth(`/api/admin/client-logs/events/${encodeURIComponent(id)}`, {
    method: "DELETE",
  });
  return unwrap(res, "删除日志失败");
}

export async function batchDeleteClientLogEvents(ids: string[]): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth("/api/admin/client-logs/events/batch-delete", {
    method: "POST",
    body: JSON.stringify({ ids }),
  });
  return unwrap(res, "批量删除日志失败");
}

export async function clearClientLogEventsApi(category?: string): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth("/api/admin/client-logs/events/clear", {
    method: "POST",
    body: JSON.stringify(category ? { category } : {}),
  });
  return unwrap(res, "清空日志失败");
}

export async function deleteClientLogBatch(batchId: string): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth(`/api/admin/client-logs/batches/${encodeURIComponent(batchId)}`, {
    method: "DELETE",
  });
  return unwrap(res, "删除上报记录失败");
}

export async function batchDeleteClientLogBatches(batchIds: string[]): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth("/api/admin/client-logs/batches/batch-delete", {
    method: "POST",
    body: JSON.stringify({ batchIds }),
  });
  return unwrap(res, "批量删除上报记录失败");
}

export async function clearClientLogBatchesApi(): Promise<{ deletedCount: number }> {
  const res = await fetchWithAuth("/api/admin/client-logs/batches/clear", {
    method: "POST",
    body: JSON.stringify({}),
  });
  return unwrap(res, "清空上报记录失败");
}

export async function fetchClientLoggingPolicy(): Promise<ClientLoggingPolicy> {
  const res = await fetchWithAuth("/api/admin/client-logs/policy");
  return unwrap(res, "加载日志策略失败");
}

export async function saveClientLoggingPolicy(policy: ClientLoggingPolicy): Promise<ClientLoggingPolicy> {
  const res = await fetchWithAuth("/api/admin/client-logs/policy", {
    method: "PUT",
    body: JSON.stringify(policy),
  });
  return unwrap(res, "保存日志策略失败");
}

export async function fetchClientLoggingPolicyHistory(): Promise<ClientLoggingPolicyHistoryItem[]> {
  const res = await fetchWithAuth("/api/admin/client-logs/policy/history");
  const data = await unwrap<{ list: ClientLoggingPolicyHistoryItem[] }>(res, "加载历史策略失败");
  return data.list;
}

export async function rollbackClientLoggingPolicy(revision: number): Promise<ClientLoggingPolicy> {
  const res = await fetchWithAuth("/api/admin/client-logs/policy/rollback", {
    method: "POST",
    body: JSON.stringify({ revision }),
  });
  return unwrap(res, "回滚策略失败");
}

export async function fetchClientLogAudits(offset: number, limit: number): Promise<ClientLogAuditPage> {
  const res = await fetchWithAuth(`/api/admin/client-logs/audits?offset=${offset}&limit=${limit}`);
  return unwrap(res, "查询审计记录失败");
}
