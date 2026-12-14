import { randomUUID } from "node:crypto";
import type { DbClient } from "./core/types";
import { publicTaskRunDetail } from "../services/musicCredentials/refreshHistory";
import { nextDelay, type TaskRow, type TaskSpec, type TaskResult, type TaskStatus, type TaskType, type ScheduleType } from "../services/scheduledTasks/types";

export const TASK_LEASE_MS = 30_000;
export class ScheduledTaskStore {
  constructor(private readonly db: DbClient) {}
  async create(spec: TaskSpec): Promise<TaskRow> {
    const now = Date.now();
    await this.db.execute("INSERT INTO scheduled_tasks(id,type,name,config_json,resource_key,schedule_type,interval_ms,min_interval_ms,max_interval_ms,enabled,status,next_run_at,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
      [spec.id, spec.type, spec.name, JSON.stringify(spec.config), spec.resourceKey ?? null, spec.scheduleType,
        spec.intervalMs ?? null, spec.minIntervalMs ?? null, spec.maxIntervalMs ?? null, spec.enabled ? 1 : 0,
        spec.enabled ? "waiting" : "paused", spec.enabled ? spec.nextRunAt ?? now : null, 1, now, now]);
    return (await this.read(spec.id))!;
  }
  read(id: string): Promise<TaskRow | null> {
    return this.db.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE id=?", [id]);
  }
  readResource(key: string): Promise<TaskRow | null> {
    return this.db.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE resource_key=?", [key]);
  }
  async page(offset: number, limit: number, filters: { status?: TaskStatus; type?: TaskType } = {}) {
    const clauses: string[] = [], params: string[] = [];
    if (filters.status) { clauses.push("status=?"); params.push(filters.status); }
    if (filters.type) { clauses.push("type=?"); params.push(filters.type); }
    const where = clauses.length ? " WHERE " + clauses.join(" AND ") : "";
    const rows = await this.db.query<TaskRow>("SELECT * FROM scheduled_tasks" + where + " ORDER BY created_at DESC,id LIMIT ? OFFSET ?", [...params, limit, offset]);
    const total = await this.db.queryOne<{ total: number }>("SELECT COUNT(*) total FROM scheduled_tasks" + where, params);
    return { rows, total: Number(total?.total ?? 0) };
  }
  async updateSchedule(id: string, revision: number, input: { name: string; scheduleType: ScheduleType; intervalMs: number | null; minIntervalMs: number | null; maxIntervalMs: number | null; replacementConfig?: unknown }) {
    const now = Date.now();
    const delay = input.scheduleType === "random" ? input.minIntervalMs! + Math.floor(Math.random() * (input.maxIntervalMs! - input.minIntervalMs! + 1)) : input.intervalMs!;
    return this.db.transaction(async tx => {
      const replacing = input.replacementConfig !== undefined;
      // 更换链接才允许重新启动已结束的探测；旧执行流水保留，当前探测会话独立重建。
      const result = replacing
        ? await tx.execute(
          "UPDATE scheduled_tasks SET name=?,schedule_type=?,interval_ms=?,min_interval_ms=?,max_interval_ms=?,config_json=?,next_run_at=CASE WHEN status='paused' THEN NULL ELSE ? END,enabled=CASE WHEN status='paused' THEN 0 ELSE 1 END,status=CASE WHEN status='paused' THEN 'paused' ELSE 'waiting' END,revision=revision+1,updated_at=? WHERE id=? AND revision=? AND type='LINK_HEALTH_CHECK' AND schedule_type<>'once' AND status IN ('waiting','paused','completed','failed','stopped') AND lease_owner IS NULL",
          [input.name,input.scheduleType,input.intervalMs,input.minIntervalMs,input.maxIntervalMs,JSON.stringify(input.replacementConfig),now,now,id,revision])
        : await tx.execute(
          "UPDATE scheduled_tasks SET name=?,schedule_type=?,interval_ms=?,min_interval_ms=?,max_interval_ms=?,next_run_at=CASE WHEN status='waiting' AND enabled=1 THEN ? ELSE NULL END,revision=revision+1,updated_at=? WHERE id=? AND revision=? AND type IN ('COOKIE_REFRESH','LINK_HEALTH_CHECK') AND schedule_type<>'once' AND status IN ('waiting','paused') AND lease_owner IS NULL",
          [input.name,input.scheduleType,input.intervalMs,input.minIntervalMs,input.maxIntervalMs,now+delay,now,id,revision]);
      if (result.affectedRows !== 1) return false;
      if (replacing) await tx.execute("DELETE FROM link_probe_sessions WHERE task_id=?", [id]);
      return true;
    });
  }
  async delete(id: string, revision: number) {
    return this.db.transaction(async tx => {
      const result = await tx.execute(
        "DELETE FROM scheduled_tasks WHERE id=? AND revision=? AND status IN ('waiting','paused','completed','failed','stopped') AND lease_owner IS NULL AND type NOT IN ('CREDENTIAL_VIP_CHECK','CREDENTIAL_GROWTH_SETTLEMENT') AND id NOT IN ('credential-contribution-check','credential-contribution-growth-settle')",
        [id,revision]);
      if (result.affectedRows !== 1) return false;
      await tx.execute("DELETE FROM scheduled_task_runs WHERE task_id=?", [id]);
      await tx.execute("DELETE FROM link_probe_sessions WHERE task_id=?", [id]);
      return true;
    });
  }
  async runs(id: string, offset: number, limit: number) {
    const rows = await this.db.query<{ detail_json: string | null } & Record<string, unknown>>("SELECT id,task_id,started_at,finished_at,outcome,detail_json FROM scheduled_task_runs WHERE task_id=? ORDER BY started_at DESC,id LIMIT ? OFFSET ?", [id, limit, offset]);
    const total = await this.db.queryOne<{ total: number }>("SELECT COUNT(*) total FROM scheduled_task_runs WHERE task_id=?", [id]);
    return { rows: rows.map(row => ({ ...row, detail_json: publicTaskRunDetail(row.detail_json) })), total: Number(total?.total ?? 0) };
  }
  async claim(now = Date.now()): Promise<TaskRow | null> {
    // 租约过期可重新认领；不会补跑全部遗漏周期。
    return this.db.transaction(async tx => {
      const due = await tx.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE enabled=1 AND status IN ('waiting','running') AND next_run_at<=? AND (lease_until IS NULL OR lease_until<=?) ORDER BY next_run_at,id LIMIT 1", [now, now]);
      if (!due) return null;
      const owner = randomUUID();
      const claimed = await tx.execute("UPDATE scheduled_tasks SET status='running',lease_owner=?,lease_until=?,last_run_at=?,updated_at=? WHERE id=? AND revision=? AND enabled=1 AND status IN ('waiting','running') AND next_run_at<=? AND (lease_until IS NULL OR lease_until<=?)",
        [owner, now + TASK_LEASE_MS, now, now, due.id, due.revision, now, now]);
      if (claimed.affectedRows !== 1) return null;
      if (due.lease_owner) await tx.execute("UPDATE scheduled_task_runs SET outcome='interrupted',finished_at=? WHERE id=? AND outcome='running'", [now, due.lease_owner]);
      await tx.execute("INSERT INTO scheduled_task_runs(id,task_id,started_at,outcome,detail_json) VALUES(?,?,?,?,?)", [owner, due.id, now, "running", JSON.stringify({taskRevision: due.revision})]);
      return { ...due, status: "running", lease_owner: owner, lease_until: now + TASK_LEASE_MS, last_run_at: now };
    });
  }
  async renew(task: TaskRow, now = Date.now()): Promise<boolean> {
    const changed = await this.db.execute("UPDATE scheduled_tasks SET lease_until=? WHERE id=? AND revision=? AND lease_owner=? AND enabled=1 AND status='running' AND lease_until>?",
      [now + TASK_LEASE_MS, task.id, task.revision, task.lease_owner, now]);
    return changed.affectedRows === 1;
  }
  async finish(task: TaskRow, result: TaskResult, at?: number): Promise<boolean> {
    return this.db.transaction(async tx => {
      const guarded = !result.guard || await result.guard(tx);
      const now = at ?? Date.now();
      if (!guarded) result = { success: false, detail: { reason: "账号版本已变化，已忽略本次结果" }, nextDelayMs: 300000 };
      const schedule = result.recurring ?? task;
      const terminal = result.terminal ?? (schedule.schedule_type === "once" && !result.pause && result.nextDelayMs === undefined
        ? result.success ? "completed" : "failed" : undefined);
      const next = terminal || result.pause ? null : result.nextRunAt ?? now + (result.nextDelayMs ?? nextDelay(schedule));
      const updated = await tx.execute("UPDATE scheduled_tasks SET status=?,enabled=?,next_run_at=?,resource_key=CASE WHEN ?=1 THEN NULL ELSE resource_key END,config_json=?,schedule_type=?,interval_ms=?,min_interval_ms=?,max_interval_ms=?,lease_owner=NULL,lease_until=NULL,updated_at=? WHERE id=? AND revision=? AND lease_owner=? AND lease_until>? AND status='running'",
        [terminal ?? (result.pause ? "paused" : "waiting"), terminal || result.pause ? 0 : 1, next, terminal ? 1 : 0,
          result.config === undefined ? task.config_json : JSON.stringify(result.config), schedule.schedule_type,
          schedule.interval_ms, schedule.min_interval_ms, schedule.max_interval_ms, now, task.id, task.revision, task.lease_owner, now]);
      if (updated.affectedRows !== 1) return false;
      if (guarded && result.commit) await result.commit(tx);
      await tx.execute("UPDATE scheduled_task_runs SET outcome=?,finished_at=?,detail_json=? WHERE id=? AND outcome='running'",
        [!guarded ? "interrupted" : result.success ? "success" : "failure", now, JSON.stringify({ ...result.detail, taskRevision: task.revision }), task.lease_owner]);
      return true;
    });
  }
  async release(task: TaskRow, now = Date.now()): Promise<void> {
    // 维护暂停时保留原探测 URL，且不把取消误判为失效。
    await this.db.transaction(async tx => {
      await tx.execute("UPDATE scheduled_tasks SET status=CASE WHEN status='running' THEN 'waiting' ELSE status END,lease_owner=NULL,lease_until=NULL,updated_at=? WHERE id=? AND lease_owner=?",
        [now, task.id, task.lease_owner]);
      await tx.execute("UPDATE scheduled_task_runs SET outcome='interrupted',finished_at=? WHERE id=? AND outcome='running'", [now, task.lease_owner]);
    });
  }
  async control(id: string, revision: number, action: "pause" | "resume" | "stop" | "run", runConfig?: unknown): Promise<boolean> {
    const now = Date.now();
    if (action === "pause" || action === "stop") {
      const task = await this.read(id);
      if (task?.type === "CREDENTIAL_GROWTH_SETTLEMENT") return false;
    }
    const status = action === "pause" ? "paused" : action === "stop" ? "stopped" : "waiting";
    const configJson = action === "run" && runConfig !== undefined ? JSON.stringify(runConfig) : null;
    return this.db.transaction(async tx => {
      const result = await tx.execute(
        "UPDATE scheduled_tasks SET enabled=?,status=?,next_run_at=?,resource_key=CASE WHEN ?=1 THEN NULL ELSE resource_key END,config_json=COALESCE(?,config_json),revision=revision+1,updated_at=? WHERE id=? AND revision=? AND status NOT IN ('completed','failed','stopped')"
          + (configJson == null ? "" : " AND status<>'running' AND lease_owner IS NULL"),
        [status === "waiting" ? 1 : 0, status, status === "waiting" ? now : null, status === "stopped" ? 1 : 0, configJson, now, id, revision]);
      if (result.affectedRows !== 1) return false;
      if (status === "stopped") await tx.execute("UPDATE link_probe_sessions SET completed_at=?,end_reason='manual_stop' WHERE task_id=? AND completed_at IS NULL", [now, id]);
      return true;
    });
  }
  async cleanRuns(now = Date.now()): Promise<void> {
    // 探测明细保留，普通日志保留 30 天；不清理进行中的记录。
    await this.db.execute("DELETE FROM scheduled_task_runs WHERE finished_at<? AND task_id IN (SELECT id FROM scheduled_tasks WHERE type IN ('COOKIE_REFRESH','CREDENTIAL_VIP_CHECK','CREDENTIAL_REWARD_SETTLEMENT','CREDENTIAL_GROWTH_SETTLEMENT'))", [now - 30 * 86400000]);
  }
}
