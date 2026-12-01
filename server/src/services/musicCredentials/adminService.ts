import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { buildMusicCredentialBase } from "../musicLinks/adapter";
import { refreshMusicCredential } from "./refresh";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings, validateCredentialSettings, writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { normalizePagination, buildPaginatedList } from "../../utils/pagination";
import { validateCookie } from "./cookie";
import { isCredentialSource, type CredentialSource } from "./pool";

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
