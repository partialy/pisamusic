import { readCredentialAuthorization } from "../../db/musicCredentialAuthorizationStore";
import { randomUUID } from "node:crypto";
import type { DbTransaction } from "../../db/core/types";
import type { TaskRow } from "../scheduledTasks/types";
import { nextDelay } from "../scheduledTasks/types";
import { isRefreshableCredentialSource, type CredentialSource } from "./pool";
import { qqKeyTimes } from "./qqCredential";

export const CREDENTIAL_REFRESH_HOUR_MS = 3600000;
export const CREDENTIAL_REFRESH_MAX_MS = 180 * 24 * CREDENTIAL_REFRESH_HOUR_MS;
const hour = CREDENTIAL_REFRESH_HOUR_MS;
export type RefreshSchedule = {
  schedule_type: "fixed" | "random";
  interval_ms: number | null;
  min_interval_ms: number | null;
  max_interval_ms: number | null;
};
export type RefreshConfig = {
  credentialId: string;
  pauseReason?: "credential" | "manual" | "reauthorize" | "configuration" | "retry_exhausted";
  failures?: number;
  phase?: "verify" | "uncertain";
  normalNextAt?: number;
};
export type RefreshCredentialRow = { id: string; source: CredentialSource; name: string; enabled: number; revision: number };

export const refreshResource = (id: string) => "credential:" + id;
export const refreshConfig = (task: Pick<TaskRow, "config_json">): RefreshConfig => JSON.parse(task.config_json);
export function refreshAccountExpression(dialect: DbTransaction["dialect"], column: string) {
  // config_json 同时包含暂停和重试状态，按凭证字段定位新旧任务。
  const extract = "JSON_EXTRACT(" + column + ", '$.credentialId')";
  return dialect === "mysql" ? "JSON_UNQUOTE(" + extract + ")" : extract;
}
export function defaultRefreshSchedule(source: CredentialSource): RefreshSchedule {
  const [min, max] = (source === "kg" || source === "kg-lite") ? [20 * 24, 26 * 24] : source === "wy" ? [30 * 24, 170 * 24] : [40, 70];
  return { schedule_type: "random", interval_ms: null, min_interval_ms: min * hour, max_interval_ms: max * hour };
}

export function scheduledRefreshAt(source: CredentialSource, schedule: RefreshSchedule, cookie: string, now = Date.now()) {
  const times = source === "qq" && cookie ? qqKeyTimes(cookie) : undefined;
  const min = schedule.min_interval_ms ?? schedule.interval_ms ?? hour;
  const max = schedule.max_interval_ms ?? schedule.interval_ms ?? hour;
  if (!times) return now + nextDelay(schedule);
  const safety = Math.min(2 * hour, Math.floor((times.end - times.start) / 4));
  const last = times.end - safety;
  const lower = Math.min(last, times.start + min);
  const upper = Math.min(last, times.start + max);
  // 已错过计划的旧票据分散在五分钟内进入队列。
  if (upper <= now) return now + Math.floor(Math.random() * 300000);
  const start = Math.max(now, lower);
  return start + Math.floor(Math.random() * (upper - start + 1));
}

export function boundRefreshTask(tx: DbTransaction, id: string, lock = false) {
  const suffix = lock && tx.dialect === "mysql" ? " FOR UPDATE" : "";
  return tx.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE resource_key=?" + suffix, [refreshResource(id)]);
}

export async function createBoundRefreshTask(tx: DbTransaction, credential: RefreshCredentialRow, cookie: string,
  options: { schedule?: RefreshSchedule; name?: string; enabled?: boolean; immediate?: boolean } = {}) {
  const id = randomUUID(), now = Date.now();
  const clientOwned=Boolean((await readCredentialAuthorization(tx,credential.id))?.auto_sync);
  const enabled = Boolean(credential.enabled) && options.enabled !== false&&!clientOwned;
  const config: RefreshConfig = { credentialId: credential.id, ...(!enabled && { pauseReason: options.enabled === false ? "manual" : "credential" }) };
  const schedule = options.schedule ?? defaultRefreshSchedule(credential.source);
  const next = enabled ? options.immediate ? now : scheduledRefreshAt(credential.source, schedule, cookie, now) : null;
  await tx.execute("INSERT INTO scheduled_tasks(id,type,name,config_json,resource_key,schedule_type,interval_ms,min_interval_ms,max_interval_ms,enabled,status,next_run_at,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [id, "COOKIE_REFRESH", options.name ?? ("自动刷新：" + credential.name).slice(0, 128), JSON.stringify(config), refreshResource(credential.id),
      schedule.schedule_type, schedule.interval_ms, schedule.min_interval_ms, schedule.max_interval_ms, enabled ? 1 : 0, enabled ? "waiting" : "paused", next, 1, now, now]);
  return (await tx.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE id=?", [id]))!;
}

export async function pauseBoundRefreshTask(tx: DbTransaction, id: string) {
  const task = await boundRefreshTask(tx, id, true);
  if (!task || task.status === "paused") return;
  await tx.execute("UPDATE scheduled_tasks SET enabled=0,status='paused',next_run_at=NULL,config_json=?,revision=revision+1,updated_at=? WHERE id=?",
    [JSON.stringify({ ...refreshConfig(task), pauseReason: "credential" }), Date.now(), task.id]);
}

export async function syncBoundRefreshTask(tx: DbTransaction, credential: RefreshCredentialRow, cookie: string,
  options: { create?: boolean; newCredential?: boolean } = {}) {
  if (!isRefreshableCredentialSource(credential.source)) return;
  if (!credential.enabled || (await readCredentialAuthorization(tx,credential.id))?.auto_sync) return pauseBoundRefreshTask(tx, credential.id);
  const task = await boundRefreshTask(tx, credential.id);
  if (!task) {
    if (options.create) await createBoundRefreshTask(tx, credential, cookie);
    return;
  }
  const config = refreshConfig(task);
  if (task.status === "paused" && config.pauseReason !== "credential" &&
      !(options.newCredential && config.pauseReason === "reauthorize")) return;
  if (task.status !== "paused" && !options.newCredential) return;
  const schedule = task.schedule_type === "once" ? defaultRefreshSchedule(credential.source) : task as RefreshSchedule;
  const now = Date.now();
  await tx.execute("UPDATE scheduled_tasks SET enabled=1,status='waiting',next_run_at=?,config_json=?,schedule_type=?,interval_ms=?,min_interval_ms=?,max_interval_ms=?,revision=revision+1,updated_at=? WHERE id=?",
    [scheduledRefreshAt(credential.source, schedule, cookie, now), JSON.stringify({ credentialId: credential.id }), schedule.schedule_type,
      schedule.interval_ms, schedule.min_interval_ms, schedule.max_interval_ms, now, task.id]);
}
