import type { DbTransaction } from "../../db/core/types";
export type TaskType = "COOKIE_REFRESH" | "LINK_HEALTH_CHECK" | "CREDENTIAL_VIP_CHECK" | "CREDENTIAL_REWARD_SETTLEMENT" | "CREDENTIAL_GROWTH_SETTLEMENT";
export type TaskStatus = "waiting" | "running" | "paused" | "completed" | "failed" | "stopped";
export type ScheduleType = "fixed" | "random" | "once";
export interface TaskRow {
  id: string; type: TaskType; name: string; config_json: string; resource_key: string | null;
  schedule_type: ScheduleType; interval_ms: number | null; min_interval_ms: number | null; max_interval_ms: number | null;
  enabled: number; status: TaskStatus; next_run_at: number | null; last_run_at: number | null;
  lease_owner: string | null; lease_until: number | null; revision: number; created_at: number; updated_at: number;
}
export interface TaskSpec {
  id: string; type: TaskType; name: string; config: unknown; resourceKey?: string;
  scheduleType: ScheduleType; intervalMs?: number; minIntervalMs?: number; maxIntervalMs?: number;
  enabled: boolean; nextRunAt?: number;
}
export interface TaskResult {
  success: boolean; detail: Record<string, unknown>; terminal?: "completed" | "failed"; nextDelayMs?: number;
  nextRunAt?: number;
  pause?: boolean;
  config?: unknown;
  recurring?: Pick<TaskRow, "schedule_type" | "interval_ms" | "min_interval_ms" | "max_interval_ms">;
  /** 凭证任务在处理任务行前按账号顺序锁定写回快照。 */
  guard?: (tx: DbTransaction) => Promise<boolean>;
  /** 在租约写入成功后同事务提交业务状态。 */
  commit?: (tx: DbTransaction) => Promise<void>;
}
export type TaskHandler = (task: TaskRow, signal: AbortSignal) => Promise<TaskResult>;
export function nextDelay(task: Pick<TaskRow, "schedule_type" | "interval_ms" | "min_interval_ms" | "max_interval_ms">): number {
  if (task.schedule_type === "random") {
    const min = Number(task.min_interval_ms), max = Number(task.max_interval_ms);
    return min + Math.floor(Math.random() * (max - min + 1));
  }
  return Number(task.interval_ms ?? 0);
}
