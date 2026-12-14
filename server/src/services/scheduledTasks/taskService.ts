import { randomUUID } from "node:crypto";
import { readCredentialAuthorization } from "../../db/musicCredentialAuthorizationStore";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import type { DbClient, DbTransaction } from "../../db/core/types";
import { credentialCipherContext, forUpdate } from "../../db/musicContributionStore";
import { CredentialKeyError, decryptCredential, encryptCredential } from "../musicCredentials/secret";
import { boundRefreshTask, CREDENTIAL_REFRESH_HOUR_MS, CREDENTIAL_REFRESH_MAX_MS, createBoundRefreshTask, defaultRefreshSchedule, refreshConfig, scheduledRefreshAt,
  type RefreshCredentialRow, type RefreshSchedule } from "../musicCredentials/credentialRefreshSchedule";
import { isRefreshableCredentialSource, type RefreshableCredentialSource } from "../musicCredentials/pool";
import { diagnoseCredential } from "../musicCredentials/diagnosticUpstream";
import type { CredentialDiagnosticResult } from "../musicCredentials/diagnosticTypes";
import { readQqIdentity } from "../musicCredentials/qqCredential";
import { CONTRIBUTION_CHECK_TASK, manualContributionTaskConfig } from "../musicCredentials/contributionJobs";
import { parseLinkRequest } from "../musicLinks/adapter";
import { trustedMusicMediaUrl } from "../musicLinks/mediaProbe";
import { LINK_SOURCES, type LinkSource, type LinkVariant } from "../musicLinks/types";
import type { TaskRow, TaskSpec } from "./types";

export class TaskAdminError extends Error {
  constructor(message: string, public readonly status = 400) { super(message); }
}
function obj(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new TaskAdminError("任务参数无效");
  return value as Record<string, unknown>;
}
function integer(value: unknown, min: number, max: number) {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < min || value > max) throw new TaskAdminError("任务间隔无效");
  return value;
}
function sourceValue(value: unknown): LinkSource {
  if (!LINK_SOURCES.includes(value as LinkSource)) throw new TaskAdminError("音源无效");
  return value as LinkSource;
}
export function publicTask(row: TaskRow) {
  const { config_json, lease_owner, resource_key, ...rest } = row;
  const { urlEncrypted, ...config } = JSON.parse(config_json);
  return { ...rest, config, credentialBound: row.type === "COOKIE_REFRESH" && Boolean(resource_key) };
}
/** 仅任务详情和修改流程可读取当前实际探测的原始链接。 */
export async function readProbeUrl(row: TaskRow): Promise<string | null> {
  if (row.type !== "LINK_HEALTH_CHECK") return null;
  const session = await getAppDb().queryOne<{ url_encrypted: string }>("SELECT url_encrypted FROM link_probe_sessions WHERE task_id=?", [row.id]);
  if (session) return decryptCredential(session.url_encrypted, "link-probe:" + row.id);
  const config = JSON.parse(row.config_json);
  return config.mode === "url" && typeof config.urlEncrypted === "string"
    ? decryptCredential(config.urlEncrypted, "probe-input:" + row.id) : null;
}

export async function createScheduledTask(input: unknown) {
  const data = obj(input), db = getAppDb(), id = randomUUID();
  const name = String(data.name ?? "").trim();
  if (!name || name.length > 128) throw new TaskAdminError("任务名称无效");
  const spec: TaskSpec = { id, name, type: "COOKIE_REFRESH", config: {}, scheduleType: "fixed", enabled: data.enabled !== false };
  if (data.type === "COOKIE_REFRESH") {
    return saveCredentialRefreshTask(String(data.credentialId ?? ""), { ...data, revision: null });
  } else if (data.type === "LINK_HEALTH_CHECK") {
    spec.type = "LINK_HEALTH_CHECK";
    spec.intervalMs = integer(data.intervalMs, 5000, 86400000);
    const source = sourceValue(data.source);
    if (typeof data.url === "string" && data.url.trim()) {
      const url = data.url.trim();
      if (url.length > 8192 || !trustedMusicMediaUrl(url, source)) throw new TaskAdminError("媒体链接格式无效");
      spec.config = { source, mode: "url", urlEncrypted: encryptCredential(url, "probe-input:" + id) };
    } else {
      const variant = data.variant as LinkVariant;
      if (!["quality", "br", "level"].includes(variant) || source === "cloud" || (source === "kg" && variant !== "quality") || (source === "wy" && variant === "quality") || (!["kg","wy"].includes(source) && variant !== "quality")) throw new TaskAdminError("音质参数无效");
      let request;
      try { request = parseLinkRequest(source, data.songId, data.quality, variant, { extra: data.extra }); } catch { throw new TaskAdminError("歌曲标识或音质无效"); }
      const credentialId = typeof data.credentialId === "string" && data.credentialId ? data.credentialId : undefined;
      if (credentialId && (await new MusicCredentialStore(db).read(credentialId))?.source !== source) throw new TaskAdminError("指定账号与音源不匹配");
      spec.config = { source, mode: "song", request, credentialId };
    }
  } else throw new TaskAdminError("任务类型无效");
  const store = new ScheduledTaskStore(db);
  if (spec.resourceKey && await store.readResource(spec.resourceKey)) throw new TaskAdminError("该账号已有刷新任务", 409);
  try { return publicTask(await store.create(spec)); } catch { throw new TaskAdminError("任务创建失败，请检查是否存在重复任务", 409); }
}
async function lockRefreshAccount(tx: DbTransaction, id: string) {
  const row = await tx.queryOne<RefreshCredentialRow & { cookie_encrypted: string }>(
    "SELECT id,source,name,enabled,revision,cookie_encrypted FROM music_source_credentials WHERE id=?" + forUpdate(tx), [id]);
  if (!row) throw new TaskAdminError("账号不存在", 404);
  if (!isRefreshableCredentialSource(row.source)) throw new TaskAdminError("该音源暂不支持刷新");
  return row;
}

export function parseRefreshSchedule(data: Record<string, unknown>, fallback?: RefreshSchedule): RefreshSchedule {
  if (data.scheduleType === undefined && fallback) return fallback;
  const hour = CREDENTIAL_REFRESH_HOUR_MS, max = CREDENTIAL_REFRESH_MAX_MS;
  if (data.scheduleType === "fixed") return { schedule_type: "fixed" as const, interval_ms: integer(data.intervalMs, hour, max), min_interval_ms: null, max_interval_ms: null };
  if (data.scheduleType !== "random") throw new TaskAdminError("刷新周期类型无效");
  const min = integer(data.minIntervalMs, hour, max);
  return { schedule_type: "random" as const, interval_ms: null, min_interval_ms: min, max_interval_ms: integer(data.maxIntervalMs, min, max) };
}

export async function getCredentialRefreshTask(id: string) {
  const db = getAppDb(), row = await new MusicCredentialStore(db).read(id);
  if (!row) throw new TaskAdminError("账号不存在", 404);
  if (!isRefreshableCredentialSource(row.source)) throw new TaskAdminError("该音源暂不支持刷新");
  const task = await boundRefreshTask(db, id);
  return { task: task ? publicTask(task) : null, defaults: defaultRefreshSchedule(row.source), credentialEnabled: Boolean(row.enabled) };
}

const refreshBatchSize = 4;
type InspectLogin = (source: RefreshableCredentialSource, cookie: string, credential?: import("../musicCredentials/kgCredentialDevice").DeviceCredential) => Promise<CredentialDiagnosticResult["status"]>;

export async function createMissingCredentialRefreshTasks(db: DbClient, after: string, inspectLogin: InspectLogin) {
  const candidates = await new MusicCredentialStore(db).listUnscheduledRefreshAccounts(after, refreshBatchSize + 1);
  const batch = candidates.slice(0, refreshBatchSize);
  const counts = { created: 0, invalid: 0, unavailable: 0, unsupported: 0, skipped: 0 };
  // 每批并发验证，网络请求在写事务之外完成。
  const checked = await Promise.all(batch.map(async row => {
    let cookie: string;
    try { cookie = decryptCredential(row.cookie_encrypted, credentialCipherContext(row.source, row.id)); }
    catch (error) {
      if (error instanceof CredentialKeyError) throw error;
      return { outcome: "unavailable" } as const;
    }
    const status = await inspectLogin(row.source, cookie,{row,cookie});
    if (status === "expired" || status === "invalid") return { outcome: "invalid" } as const;
    if (status !== "valid") return { outcome: "unavailable" } as const;
    if (row.source === "qq" && readQqIdentity(cookie).wx) return { outcome: "unsupported" } as const;
    return { row, cookie } as const;
  }));
  for (const entry of checked) {
    if (entry.outcome !== undefined) {
      counts[entry.outcome]++;
      continue;
    }
    const { row, cookie } = entry;
    const created = await db.transaction(async tx => {
      const current = await tx.queryOne<RefreshCredentialRow>(
        "SELECT id,source,name,enabled,revision FROM music_source_credentials WHERE id=? AND revision=? AND enabled=1 AND status<>'invalid'" + forUpdate(tx),
        [row.id, row.revision]);
      if (!current || await boundRefreshTask(tx, row.id, true)) return false;
      await createBoundRefreshTask(tx, current, cookie);
      return true;
    });
    counts[created ? "created" : "skipped"]++;
  }
  return { ...counts, nextCursor: candidates.length > batch.length ? batch[batch.length - 1].id : null };
}

export async function backfillCredentialRefreshTasks(after: unknown) {
  if (after !== undefined && (typeof after !== "string" || after.length > 128)) throw new TaskAdminError("任务扫描游标无效");
  const { bootstrap } = await readAppConfig();
  return createMissingCredentialRefreshTasks(getAppDb(), after ?? "", async (source, cookie, credential) =>
    (await diagnoseCredential(source, "login", cookie, bootstrap,{credential})).status);
}

export async function saveCredentialRefreshTask(id: string, input: unknown) {
  const data = obj(input);
  if (data.enabled !== undefined && typeof data.enabled !== "boolean") throw new TaskAdminError("任务启用状态无效");
  return getAppDb().transaction(async tx => {
    const row = await lockRefreshAccount(tx, id);
    const task = await boundRefreshTask(tx, id, true);
    if ((task && (Number(task.revision) !== data.revision || data.taskId !== undefined && data.taskId !== task.id)) ||
        (!task && data.revision != null)) throw new TaskAdminError("任务已变化，请重新加载", 409);
    if (task?.status === "running" || task?.lease_owner) throw new TaskAdminError("任务正在执行，请稍后再编辑", 409);
    const fallback = task && task.schedule_type !== "once" ? task as RefreshSchedule : defaultRefreshSchedule(row.source);
    const schedule = parseRefreshSchedule(data, fallback);
    const name = data.name == null ? task?.name : String(data.name).trim();
    if (name !== undefined && (!name || name.length > 128)) throw new TaskAdminError("任务名称无效");
    const cookie = row.cookie_encrypted ? decryptCredential(row.cookie_encrypted, credentialCipherContext(row.source, id)) : "";
    if (!task) return publicTask(await createBoundRefreshTask(tx, row, cookie, { schedule, name, enabled: data.enabled !== false }));
    const current = refreshConfig(task), now = Date.now();
    const enabled = Boolean(row.enabled) && (data.enabled === undefined ? Boolean(task.enabled) : data.enabled);
    const periodic = scheduledRefreshAt(row.source, schedule, cookie, now);
    const config = data.enabled === false ? { ...current, pauseReason: "manual" }
      : enabled ? { ...current, pauseReason: undefined, ...(data.enabled === true && { failures: 0 }) }
        : { ...current, pauseReason: current.pauseReason ?? "credential" };
    if (config.phase === "verify") config.normalNextAt = periodic;
    const next = !enabled ? null : config.phase || Number(config.failures) > 0 ? task.next_run_at ?? now : periodic;
    const updated = await tx.execute("UPDATE scheduled_tasks SET name=?,schedule_type=?,interval_ms=?,min_interval_ms=?,max_interval_ms=?,enabled=?,status=?,next_run_at=?,config_json=?,revision=revision+1,updated_at=? WHERE id=? AND revision=? AND lease_owner IS NULL",
      [name ?? task.name, schedule.schedule_type, schedule.interval_ms, schedule.min_interval_ms, schedule.max_interval_ms, enabled ? 1 : 0,
        enabled ? "waiting" : "paused", next, JSON.stringify(config), now, task.id, task.revision]);
    if (!updated.affectedRows) throw new TaskAdminError("任务已变化，请重新加载", 409);
    return publicTask((await tx.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE id=?", [task.id]))!);
  });
}

export async function queueCredentialRefresh(id: string, expectedTaskRevision?: number) {
  return getAppDb().transaction(async tx => {
    const row = await lockRefreshAccount(tx, id);
    if (!row.enabled) throw new TaskAdminError("账号已停用", 409);
    const task = await boundRefreshTask(tx, id, true);
    if (expectedTaskRevision !== undefined && expectedTaskRevision !== Number(task?.revision)) throw new TaskAdminError("任务已变化，请重新加载", 409);
    if (!task) {
      const created = await createBoundRefreshTask(tx, row, "", { immediate: true });
      return { success: true, reason: "已提交刷新任务", taskId: created.id, taskRevision: created.revision };
    }
    if (task.status === "running" || task.lease_owner) {
      return { success: true, reason: "账号刷新正在执行", taskId: task.id, taskRevision: task.revision, runId: task.lease_owner };
    }
    if (task.status === "paused") return { success: false, reason: "刷新任务已暂停，请先在任务配置中恢复" };
    const now = Date.now();
    const updated = await tx.execute("UPDATE scheduled_tasks SET enabled=1,status='waiting',next_run_at=?,revision=revision+1,updated_at=? WHERE id=? AND revision=? AND status='waiting' AND lease_owner IS NULL",
      [now, now, task.id, task.revision]);
    if (!updated.affectedRows) throw new TaskAdminError("任务已变更，请重试", 409);
    return { success: true, reason: "已提交刷新任务", taskId: task.id, taskRevision: Number(task.revision) + 1 };
  });
}

export async function controlScheduledTask(id: string, revision: number, action: "pause" | "resume" | "stop" | "run") {
  const store = new ScheduledTaskStore(getAppDb()), task = await store.read(id);
  if (!task) throw new TaskAdminError("任务不存在", 404);
  if (task.type === "COOKIE_REFRESH" && task.resource_key) {
    const { credentialId } = refreshConfig(task);
    if (action === "run") {
      const ticket = await queueCredentialRefresh(credentialId, revision);
      if (!ticket.success) throw new TaskAdminError(ticket.reason, 409);
      const updated = await store.read(id);
      if (!updated) throw new TaskAdminError("任务已删除", 409);
      return publicTask(updated);
    }
    return saveCredentialRefreshTask(credentialId, { taskId: id, revision, enabled: action === "resume" });
  }
  const runConfig = action === "run" && task.id === CONTRIBUTION_CHECK_TASK ? manualContributionTaskConfig(task.config_json) : undefined;
  if (!await store.control(id, revision, action, runConfig)) throw new TaskAdminError("任务状态已变化，请重新加载", 409);
  const updated = await store.read(id);
  if (!updated) throw new TaskAdminError("任务已删除", 409);
  return publicTask(updated);
}

export async function updateScheduledTask(id: string, input: unknown) {
  const data = obj(input), store = new ScheduledTaskStore(getAppDb());
  const row = await store.read(id);
  if (!row) throw new TaskAdminError("任务不存在",404);
  if (!Number.isSafeInteger(data.revision) || Number(row.revision) !== data.revision) throw new TaskAdminError("任务状态已变化，请重新加载",409);
  if (row.type === "COOKIE_REFRESH" && row.resource_key) {
    if (data.url !== undefined) throw new TaskAdminError("仅链接健康检测任务支持修改媒体链接");
    return saveCredentialRefreshTask(refreshConfig(row).credentialId, { ...data, taskId: id });
  }
  if (!["COOKIE_REFRESH","LINK_HEALTH_CHECK"].includes(row.type) || row.schedule_type === "once") throw new TaskAdminError("该任务不支持修改周期");
  const name = String(data.name ?? "").trim();
  if (!name || name.length > 128) throw new TaskAdminError("任务名称无效");
  if (row.type === "LINK_HEALTH_CHECK" && data.scheduleType !== undefined && data.scheduleType !== "fixed") {
    throw new TaskAdminError("任务周期类型无效");
  }
  const schedule: RefreshSchedule = row.type === "COOKIE_REFRESH" ? parseRefreshSchedule(data) : {
    schedule_type: "fixed", interval_ms: integer(data.intervalMs, 5000, 86400000), min_interval_ms: null, max_interval_ms: null,
  };
  let replacementConfig: unknown;
  if (data.url !== undefined) {
    if (row.type !== "LINK_HEALTH_CHECK" || typeof data.url !== "string") throw new TaskAdminError("仅链接健康检测任务支持修改媒体链接");
    const url = data.url.trim(), config = JSON.parse(row.config_json);
    const source = sourceValue(config.source);
    if (!url || url.length > 8192 || !trustedMusicMediaUrl(url, source)) throw new TaskAdminError("媒体链接格式无效");
    if (url !== await readProbeUrl(row)) {
      replacementConfig = { source, mode: "url", urlEncrypted: encryptCredential(url, "probe-input:" + id) };
    }
  }
  const { schedule_type: scheduleType, interval_ms: intervalMs, min_interval_ms: minIntervalMs, max_interval_ms: maxIntervalMs } = schedule;
  if (!await store.updateSchedule(id, Number(data.revision), {name,scheduleType,intervalMs,minIntervalMs,maxIntervalMs,replacementConfig})) throw new TaskAdminError("任务正在执行、状态已变化或已结束（结束的探测须更换链接），请刷新",409);
  const updated = await store.read(id);
  if (!updated) throw new TaskAdminError("任务已删除",409);
  return publicTask(updated);
}
export async function deleteScheduledTask(id: string, input: unknown) {
  const data = obj(input);
  if (!Number.isSafeInteger(data.revision)) throw new TaskAdminError("任务版本无效");
  const store = new ScheduledTaskStore(getAppDb()), row = await store.read(id);
  if (!row) throw new TaskAdminError("任务不存在",404);
  if (["CREDENTIAL_VIP_CHECK","CREDENTIAL_GROWTH_SETTLEMENT"].includes(row.type) || ["credential-contribution-check","credential-contribution-growth-settle"].includes(id)) throw new TaskAdminError("系统巡检任务不可删除，请前往萤火计划关闭");
  if (row.type === "COOKIE_REFRESH" && row.resource_key) throw new TaskAdminError("凭证绑定任务请在账号任务配置中停用", 409);
  if (!await store.delete(id,Number(data.revision))) throw new TaskAdminError("任务正在执行或状态已变化，请暂停或停止后刷新重试",409);
  return {deleted:true,id};
}
