import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { beijingDay } from "../../db/system/credentialContributionPolicyStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings, validateCredentialSettings, writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { normalizePagination, buildPaginatedList } from "../../utils/pagination";
import { validateCookie } from "./cookie";
import { isCredentialSource, type CredentialSource } from "./pool";
import { diagnoseCredential, isDiagnosticSource } from "./diagnosticUpstream";
import type { CredentialDiagnosticResult, CredentialDiagnosticStep } from "./diagnosticTypes";
import { MusicLinkError } from "../musicLinks/types";
import { normalizeYoutubeBrowserCredential } from "../youtube/browserCredential";
import { validateYoutubeCredential, YoutubeServiceError } from "../youtube/client";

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
async function checkedBrowserJson(value: unknown) {
  if (typeof value !== "string") throw new CredentialAdminError("请选择 browser.json 文件");
  let normalized: string;
  try { normalized = normalizeYoutubeBrowserCredential(value); }
  catch (error) { throw new CredentialAdminError(error instanceof Error ? error.message : "browser.json 格式无效"); }
  try { await validateYoutubeCredential(normalized); }
  catch (error) {
    if (error instanceof MusicLinkError) throw new CredentialAdminError(error.message, error.status);
    throw error;
  }
  return { normalized, checkedAt: Date.now() };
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
export async function listAdminCredentials(rawSource: unknown, offset: unknown, limit: unknown, rawOrigin?: unknown) {
  const page = normalizePagination(offset, limit);
  const db = getAppDb();
  const origin = rawOrigin === "contributed" || rawOrigin === "admin" ? rawOrigin : "all";
  const allRows = await new MusicCredentialStore(db).list(source(rawSource));
  const filtered = origin === "contributed"
    ? allRows.filter(row => Boolean(row.submitted_by_user_id))
    : origin === "admin"
      ? allRows.filter(row => !row.submitted_by_user_id)
      : allRows;
  const slice = filtered.slice(page.offset, page.offset + page.limit);
  const contributedIds = slice.filter(row => row.submitted_by_user_id).map(row => row.id);
  const userIds = [...new Set(slice.map(row => row.submitted_by_user_id).filter((id): id is string => Boolean(id)))];
  type ContribMeta = {
    credential_id: string; review_status: string; review_mode: string; check_status: string;
    valid_until: number | null; next_check_at: number | null; checked_at: number | null;
    check_failures: number; manual_disabled: number; withdrawn_at: number | null;
  };
  const contribById = new Map<string, ContribMeta>();
  const todayById = new Map<string, number>();
  const userById = new Map<string, { username: string; display_name: string | null }>();
  if (contributedIds.length) {
    const slots = contributedIds.map(() => "?").join(",");
    const [contribs, stats] = await Promise.all([
      db.query<ContribMeta>(`SELECT credential_id,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at FROM music_credential_contributions WHERE credential_id IN (${slots})`, contributedIds),
      db.query<{ credential_id: string; rewardable_count: number }>(`SELECT credential_id,rewardable_count FROM music_credential_daily_stats WHERE day_key=? AND credential_id IN (${slots})`, [beijingDay(), ...contributedIds]),
    ]);
    for (const c of contribs) contribById.set(c.credential_id, c);
    for (const s of stats) todayById.set(s.credential_id, Number(s.rewardable_count ?? 0));
  }
  if (userIds.length) {
    const slots = userIds.map(() => "?").join(",");
    const users = await db.query<{ id: string; username: string; display_name: string | null }>(`SELECT id,username,display_name FROM users WHERE id IN (${slots})`, userIds);
    for (const u of users) userById.set(u.id, { username: u.username, display_name: u.display_name });
  }
  const enriched = slice.map(row => {
    if (!row.submitted_by_user_id) return { ...row, contribution: null };
    const meta = contribById.get(row.id);
    const owner = userById.get(row.submitted_by_user_id);
    return {
      ...row,
      contribution: {
        userId: row.submitted_by_user_id,
        username: owner?.username ?? null,
        displayName: owner?.display_name ?? null,
        reviewStatus: meta?.review_status ?? null,
        reviewMode: meta?.review_mode ?? null,
        checkStatus: meta?.check_status ?? null,
        validUntil: meta?.valid_until == null ? null : Number(meta.valid_until),
        nextCheckAt: meta?.next_check_at == null ? null : Number(meta.next_check_at),
        checkedAt: meta?.checked_at == null ? null : Number(meta.checked_at),
        checkFailures: Number(meta?.check_failures ?? 0),
        manualDisabled: Boolean(meta?.manual_disabled),
        withdrawnAt: meta?.withdrawn_at == null ? null : Number(meta.withdrawn_at),
        todayCount: todayById.get(row.id) ?? 0,
      },
    };
  });
  return buildPaginatedList(enriched, filtered.length, page.offset, page.limit);
}
export async function createAdminCredential(body: unknown) {
  const input = record(body);
  const store = new MusicCredentialStore(getAppDb());
  const credentialSource = source(input.source), credentialName = name(input.name);
  const credentialPriority = input.priority === undefined ? 0 : priority(input.priority);
  const browser = credentialSource === "yt" ? await checkedBrowserJson(input.browserJson) : undefined;
  const id = await store.create({ source: credentialSource, name: credentialName,
    cookie: browser?.normalized ?? (input.legacy === undefined ? cookie(input.cookie) : legacyCookie(input.legacy)),
    priority: credentialPriority, browserVerifiedAt: browser?.checkedAt });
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
  const account = await store.read(id), expected = revision(input.revision);
  if (!account || account.revision !== expected) throw new CredentialAdminError("账号已修改或不存在，请重新加载", 409);
  if (account.submitted_by_user_id) throw new CredentialAdminError("投稿账号请由本人更新凭据", 409);
  const browser = account.source === "yt" ? await checkedBrowserJson(input.browserJson) : undefined;
  if (!await store.replaceCookie(id, expected, browser?.normalized ?? cookie(input.cookie), false, undefined, browser?.checkedAt)) {
    throw new CredentialAdminError("账号已修改或不存在，请重新加载", 409);
  }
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

export async function getAdminCredentialDiagnostic(id: string) {
  const saved = await new MusicCredentialStore(getAppDb()).readDiagnostic(id);
  if (!saved) throw new CredentialAdminError("账号不存在", 404);
  if (saved.source !== "yt" && !isDiagnosticSource(saved.source)) throw new CredentialAdminError("该音源暂不支持账号检测");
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
  if (row.source === "yt") {
    if (mode !== "login") throw new CredentialAdminError("YouTube 只支持登录状态检测");
    let result: CredentialDiagnosticResult;
    try {
      await validateYoutubeCredential(cookie);
      result = { mode, status: "valid", message: "YouTube 登录状态有效", checkedAt: Date.now(), httpStatus: 200 };
    } catch (error) {
      if (!(error instanceof MusicLinkError)) throw error;
      result = {
        mode, status: error instanceof YoutubeServiceError && error.code === "CREDENTIAL_INVALID" ? "expired" : "unavailable",
        message: error.message, checkedAt: Date.now(),
      };
    }
    if (!await store.saveDiagnostic(id, row.revision, result)) throw new CredentialAdminError("账号已修改或删除，请重新检测", 409);
    return result;
  }
  if (!isDiagnosticSource(row.source)) throw new CredentialAdminError("该音源暂不支持账号检测");
  const { bootstrap } = await readAppConfig();
  const steps: CredentialDiagnosticStep[] = [];
  const outcome = await diagnoseCredential(row.source, mode, cookie, bootstrap, { onStep: step => steps.push(step) });
  const result: CredentialDiagnosticResult = { ...outcome, mode, checkedAt: Date.now() };
  if (!await store.saveDiagnostic(id, row.revision, result, steps)) throw new CredentialAdminError("账号已修改或删除，请重新检测", 409);
  return result;
}
