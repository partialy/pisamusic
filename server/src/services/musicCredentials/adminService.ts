import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { buildMusicCredentialBase } from "../musicLinks/adapter";
import { refreshMusicCredential } from "./refresh";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings, validateCredentialSettings, writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { normalizePagination, buildPaginatedList } from "../../utils/pagination";
import { validateCookie } from "./cookie";
import { isCredentialSource, type CredentialSource } from "./pool";
import { diagnoseCredential, isDiagnosticSource } from "./diagnosticUpstream";
import type { CredentialDiagnosticResult, CredentialDiagnosticStep } from "./diagnosticTypes";

export class CredentialAdminError extends Error {
  constructor(message: string, public readonly status = 400) { super(message); }
}
function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new CredentialAdminError("请求参数无效");
  return value as Record<string, unknown>;
}
function source(value: unknown): CredentialSource {
  if (!isCredentialSource(value)) throw new CredentialAdminError("不支持的托管音源");
  return value;
}
function revision(value: unknown): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 1) throw new CredentialAdminError("凭据版本无效");
  return value;
}
function name(value: unknown): string {
  if (typeof value !== "string" || !value.trim() || [...value.trim()].length > 128) throw new CredentialAdminError("账号名称无效");
  return value.trim();
}
function priority(value: unknown): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0 || value > 100000) throw new CredentialAdminError("优先级无效");
  return value;
}
function cookie(value: unknown): string {
  if (typeof value !== "string") throw new CredentialAdminError("Cookie 格式无效");
  try { return validateCookie(value); } catch { throw new CredentialAdminError("Cookie 格式无效"); }
}
export function legacyCookie(value: unknown): string {
  const data = record(value);
  if (!Array.isArray(data.cookies) || !data.cookies.length) throw new CredentialAdminError("旧版 Cookie 文件格式无效");
  const raw = data.cookies.map(entry => {
    const item = record(entry);
    if (typeof item.name !== "string" || typeof item.value !== "string" || /[;=]/.test(item.name) || item.value.includes(";")) throw new CredentialAdminError("旧版 Cookie 字段无效");
    return item.name + "=" + item.value;
  }).join("; ");
  return cookie(raw);
}
export async function listAdminCredentials(rawSource: unknown, offset: unknown, limit: unknown) {
  const page = normalizePagination(offset, limit);
  const rows = await new MusicCredentialStore(getAppDb()).list(source(rawSource));
  return buildPaginatedList(rows.slice(page.offset, page.offset + page.limit), rows.length, page.offset, page.limit);
}
export async function createAdminCredential(body: unknown) {
  const input = record(body);
  const store = new MusicCredentialStore(getAppDb());
  const id = await store.create({ source: source(input.source), name: name(input.name),
    cookie: input.legacy === undefined ? cookie(input.cookie) : legacyCookie(input.legacy),
    priority: input.priority === undefined ? 0 : priority(input.priority) });
  return store.read(id);
}
export async function updateAdminCredential(id: string, body: unknown) {
  const input = record(body);
  if (typeof input.enabled !== "boolean") throw new CredentialAdminError("启用状态无效");
  const store = new MusicCredentialStore(getAppDb());
  if (!await store.updateAccount(id, revision(input.revision), { name: name(input.name), enabled: input.enabled, priority: priority(input.priority) })) throw new CredentialAdminError("账号已修改或不存在，请重新加载", 409);
  return store.read(id);
}
export async function replaceAdminCredentialCookie(id: string, body: unknown) {
  const input = record(body);
  const store = new MusicCredentialStore(getAppDb());
  if (!await store.replaceCookie(id, revision(input.revision), cookie(input.cookie))) throw new CredentialAdminError("账号已修改或不存在，请重新加载", 409);
  return store.read(id);
}
export async function deleteAdminCredential(id: string) {
  const deleted = await new MusicCredentialStore(getAppDb()).deleteAccount(id);
  if (!deleted) throw new CredentialAdminError("账号不存在", 404);
  return { deleted: true };
}
export function getAdminCredentialSettings() { return readCredentialSettings(getAppDb()); }
export async function saveAdminCredentialSettings(body: unknown) {
  let config;
  try { config = validateCredentialSettings(body); } catch { throw new CredentialAdminError("账号池策略或网易云参数无效"); }
  await writeCredentialSettings(getAppDb(), config);
  return config;
}

export async function runAdminCredentialRefresh(id: string, signal?: AbortSignal) {
  const { bootstrap } = await readAppConfig();
  return refreshMusicCredential(getAppDb(), id, source => buildMusicCredentialBase(source, bootstrap), bootstrap.gatewaySign, { signal });
}

export async function getAdminCredentialDiagnostic(id: string) {
  const saved = await new MusicCredentialStore(getAppDb()).readDiagnostic(id);
  if (!saved) throw new CredentialAdminError("账号不存在", 404);
  if (!isDiagnosticSource(saved.source)) throw new CredentialAdminError("该音源暂不支持账号检测");
  return { lastResult: saved.lastResult };
}

export async function getAdminCredentialDiagnosticResponse(id: string, input: unknown) {
  const checkedAt = Number(input);
  if (typeof input !== "string" || !Number.isSafeInteger(checkedAt) || checkedAt <= 0) throw new CredentialAdminError("检测时间无效");
  const result = await new MusicCredentialStore(getAppDb()).readDiagnosticResponse(id, checkedAt);
  if (!result) throw new CredentialAdminError("账号不存在", 404);
  if (!result.steps) throw new CredentialAdminError("检测记录已变更，请重新打开弹窗", 409);
  return result;
}

export async function runAdminCredentialDiagnostic(id: string, body: unknown) {
  const mode = record(body).mode;
  if (mode !== "login" && mode !== "profile") throw new CredentialAdminError("检测类型无效");
  const store = new MusicCredentialStore(getAppDb());
  const credential = await store.readSecret(id);
  if (!credential) throw new CredentialAdminError("账号不存在", 404);
  const { row, cookie } = credential;
  if (!isDiagnosticSource(row.source)) throw new CredentialAdminError("该音源暂不支持账号检测");
  const { bootstrap } = await readAppConfig();
  const steps: CredentialDiagnosticStep[] = [];
  const outcome = await diagnoseCredential(row.source, mode, cookie, bootstrap, { onStep: step => steps.push(step) });
  const result: CredentialDiagnosticResult = { ...outcome, mode, checkedAt: Date.now() };
  if (!await store.saveDiagnostic(id, row.revision, result, steps)) throw new CredentialAdminError("账号已修改或删除，请重新检测", 409);
  return result;
}
