import { randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { ScheduledTaskStore } from "../../db/scheduledTaskStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { encryptCredential, decryptCredential } from "../musicCredentials/secret";
import { isRefreshableCredentialSource } from "../musicCredentials/pool";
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
  return { ...rest, config };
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
    const credentialId = String(data.credentialId ?? "");
    const cred = await new MusicCredentialStore(db).read(credentialId);
    if (!cred) throw new TaskAdminError("账号不存在", 404);
    if (!isRefreshableCredentialSource(cred.source)) throw new TaskAdminError("该音源暂不支持自动或手动刷新", 400);
    spec.config = { credentialId };
    spec.resourceKey = "credential:" + credentialId;
    if (data.scheduleType === "random") {
      spec.scheduleType = "random";
      spec.minIntervalMs = integer(data.minIntervalMs, 3600000, 30 * 86400000);
      spec.maxIntervalMs = integer(data.maxIntervalMs, spec.minIntervalMs, 30 * 86400000);
    } else if (data.scheduleType === "fixed") {
      spec.intervalMs = integer(data.intervalMs, 3600000, 30 * 86400000);
    } else throw new TaskAdminError("刷新周期类型无效");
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
export async function queueCredentialRefresh(id: string) {
  const db = getAppDb(), store = new ScheduledTaskStore(db);
  const row = await new MusicCredentialStore(db).read(id);
  if (!row || !row.enabled) throw new TaskAdminError("账号不存在或已禁用", 404);
  if (!isRefreshableCredentialSource(row.source)) throw new TaskAdminError("该音源暂不支持自动或手动刷新", 400);
  const key = "credential:" + id, task = await store.readResource(key);
  if (task) {
    if (task.status === "running" || task.lease_owner) return { success: true, reason: "账号刷新正在执行", taskId: task.id, taskRevision: task.revision, runId: task.lease_owner };
    if (task.status === "paused") return { success: false, reason: "刷新任务已暂停，请先恢复" };
    if (!await store.control(task.id, task.revision, "run")) throw new TaskAdminError("任务已变更，请重试", 409);
    return { success: true, reason: "已提交刷新任务", taskId: task.id, taskRevision: task.revision + 1 };
  }
  try {
    const created = await store.create({ id: randomUUID(), type: "COOKIE_REFRESH", name: "手动刷新：" + row.name, config: { credentialId: id }, resourceKey: key, scheduleType: "once", enabled: true });
    return { success: true, reason: "已提交刷新任务", taskId: created.id, taskRevision: created.revision };
  } catch { throw new TaskAdminError("已有刷新任务，请稍后重试", 409); }
}

export async function updateScheduledTask(id: string, input: unknown) {
  const data = obj(input), store = new ScheduledTaskStore(getAppDb());
  const row = await store.read(id);
  if (!row) throw new TaskAdminError("任务不存在",404);
  if (!Number.isSafeInteger(data.revision) || Number(row.revision) !== data.revision) throw new TaskAdminError("任务状态已变化，请重新加载",409);
  if (!["COOKIE_REFRESH","LINK_HEALTH_CHECK"].includes(row.type) || row.schedule_type === "once") throw new TaskAdminError("该任务不支持修改周期");
  const name = String(data.name ?? "").trim();
  if (!name || name.length > 128) throw new TaskAdminError("任务名称无效");
  const scheduleType = row.type === "LINK_HEALTH_CHECK" && data.scheduleType === undefined ? "fixed" : data.scheduleType;
  let intervalMs: number | null = null, minIntervalMs: number | null = null, maxIntervalMs: number | null = null;
  if (scheduleType === "random" && row.type === "COOKIE_REFRESH") {
    minIntervalMs = integer(data.minIntervalMs,3600000,30*86400000);
    maxIntervalMs = integer(data.maxIntervalMs,minIntervalMs,30*86400000);
  } else if (scheduleType === "fixed") {
    intervalMs = integer(data.intervalMs,row.type === "COOKIE_REFRESH" ? 3600000 : 5000,row.type === "COOKIE_REFRESH" ? 30*86400000 : 86400000);
  } else throw new TaskAdminError("任务周期类型无效");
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
  if (!await store.delete(id,Number(data.revision))) throw new TaskAdminError("任务正在执行或状态已变化，请暂停或停止后刷新重试",409);
  return {deleted:true,id};
}