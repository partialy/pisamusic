import type { DbClient } from "../../db/core/types";
import { refreshAccountExpression } from "./credentialRefreshSchedule";
import { decryptCredential } from "./secret";
import type { RefreshResponse } from "./refreshResponse";

interface RunRow { id: string; task_id: string; started_at: number; finished_at: number | null; outcome: string; detail_json: string | null }
interface TaskState { id: string; revision: number; status: string; lease_owner: string | null }
const parse = (value: string | null): Record<string, unknown> => {
  try { return JSON.parse(value ?? "{}") ?? {}; } catch { return {}; }
};
const fields = "r.id,r.task_id,r.started_at,r.finished_at,r.outcome,r.detail_json";
export function publicRefreshRun(row: RunRow) {
  const detail = parse(row.detail_json);
  const { detail_json, ...rest } = row;
  return { ...rest, reason: typeof detail.reason === "string" ? detail.reason : null, hasResponse: typeof detail.responseEncrypted === "string" };
}
export function publicTaskRunDetail(value: string | null): string | null {
  if (!value) return value;
  const { responseEncrypted, ...detail } = parse(value);
  return JSON.stringify(detail);
}
export class RefreshHistoryStore {
  constructor(private readonly db: DbClient) {}
  private get join() {
    return " FROM scheduled_task_runs r JOIN scheduled_tasks t ON t.id=r.task_id WHERE t.type='COOKIE_REFRESH' AND "
      + refreshAccountExpression(this.db.dialect, "t.config_json") + "=?";
  }
  async page(credentialId: string, offset: number, limit: number) {
    const rows = await this.db.query<RunRow>("SELECT " + fields + this.join + " ORDER BY r.started_at DESC,r.id LIMIT ? OFFSET ?", [credentialId, limit, offset]);
    const total = await this.db.queryOne<{total: number}>("SELECT COUNT(*) total" + this.join, [credentialId]);
    return { list: rows.map(publicRefreshRun), total: Number(total?.total ?? 0) };
  }
  async response(credentialId: string, runId: string): Promise<RefreshResponse | null> {
    const row = await this.db.queryOne<RunRow>("SELECT " + fields + this.join + " AND r.id=?", [credentialId, runId]);
    const encrypted = parse(row?.detail_json ?? null).responseEncrypted;
    if (typeof encrypted !== "string") return null;
    return JSON.parse(decryptCredential(encrypted, "refresh-response:" + credentialId + ":" + runId)) as RefreshResponse;
  }
  async status(credentialId: string, taskId: string, revision: number, runId?: string) {
    const task = await this.db.queryOne<TaskState>("SELECT id,revision,status,lease_owner FROM scheduled_tasks WHERE id=? AND type='COOKIE_REFRESH' AND "
      + refreshAccountExpression(this.db.dialect, "config_json") + "=?", [taskId, credentialId]);
    if (!task) return null;
    // 指定正在执行的 runId 时精确查询；否则按提交后的任务 revision 识别本次执行，避免误读上次周期任务。
    const rows = runId
      ? await this.db.query<RunRow>("SELECT " + fields + this.join + " AND t.id=? AND r.id=?", [credentialId, taskId, runId])
      : await this.db.query<RunRow>("SELECT " + fields + this.join + " AND t.id=? ORDER BY r.started_at DESC,r.id LIMIT 100", [credentialId, taskId]);
    const matched = rows.find(row => runId ? row.id === runId : Number(parse(row.detail_json).taskRevision) === revision);
    if (matched) return { status: matched.outcome, run: publicRefreshRun(matched) };
    if (Number(task.revision) !== revision || ["paused","stopped","completed","failed"].includes(task.status)) return { status: "interrupted", run: null };
    return { status: task.status === "running" ? "running" : "waiting", run: null };
  }
}
