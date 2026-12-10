import { fetchWithAuth, parseJson } from "./client";
export interface TaskRow {
  id: string; name: string; type: "COOKIE_REFRESH" | "LINK_HEALTH_CHECK" | "CREDENTIAL_VIP_CHECK" | "CREDENTIAL_REWARD_SETTLEMENT" | "CREDENTIAL_GROWTH_SETTLEMENT"; status: string; enabled: number; revision: number;
  schedule_type: string; interval_ms: number | null; min_interval_ms: number | null; max_interval_ms: number | null;
  next_run_at: number | null; last_run_at: number | null; config: Record<string, unknown>; lease_until?: number | null; credentialBound?: boolean;
}
export interface TaskRun { id: string; started_at: number; finished_at: number | null; outcome: string; detail_json: string | null }
export interface ProbeSession {
  source: string; credential_id: string | null; song_id: string | null; quality: string | null;
  fetched_at: number | null; first_checked_at: number | null; last_success_at: number | null; first_failed_at: number | null;
  last_probe_at: number | null; completed_at: number | null; success_count: number; failure_count: number; end_reason: string | null; gaps_json: string;
}
const base = "/api/admin/scheduled-tasks";
async function request<T>(path: string, init?: RequestInit) {
  const res = await fetchWithAuth(base + path, init), result = await parseJson<T>(res);
  if (!res.ok || !result.success || result.data == null) throw new Error(result.msg || "定时任务操作失败");
  return result.data;
}
export const getTasks = (page: number, size: number, status?: string, type?: string) => {
  const params = new URLSearchParams({offset:String((page-1)*size),limit:String(size)});
  if(status) params.set("status",status);
  if(type) params.set("type",type);
  return request<{list:TaskRow[];total:number}>("?"+params.toString());
};
export const updateTask = (id:string, body:unknown) => request<TaskRow>("/"+encodeURIComponent(id),{method:"PATCH",body:JSON.stringify(body)});
export const deleteTask = (row:TaskRow) => request<{deleted:boolean;id:string}>("/"+encodeURIComponent(row.id),{method:"DELETE",body:JSON.stringify({revision:row.revision})});
export const createTask = (body: unknown) => request<TaskRow>("", { method: "POST", body: JSON.stringify(body) });
export const controlTask = (row: TaskRow, action: string) => request<TaskRow>("/" + encodeURIComponent(row.id) + "/control", {method:"POST", body:JSON.stringify({revision:row.revision,action})});
export const getTaskDetail = (id: string) => request<{task: TaskRow; session: ProbeSession | null; probeUrl?: string | null}>("/" + encodeURIComponent(id));
export const getTaskRuns = (id: string, page: number, size: number) => request<{list:TaskRun[];total:number}>("/" + encodeURIComponent(id) + "/runs?offset=" + (page-1)*size + "&limit=" + size);
