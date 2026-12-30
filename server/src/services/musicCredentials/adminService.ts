import { readCredentialAuthorization, publicAuthorization, type AuthorizationRow } from "../../db/musicCredentialAuthorizationStore";
import { readKgCredentialDeviceSummary } from "./kgCredentialDevice";
import { getAppDb } from "../../db/appDb";
import { readAppConfig } from "../../db/configStore";
import { beijingDay } from "../../db/system/credentialContributionPolicyStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readCredentialSettings, validateCredentialSettings, writeCredentialSettings, parseKg20028TestHashes } from "../../db/system/musicCredentialSettingsStore";
import { Restore20028Error, disableCredentialFor20028, isKg20028Source, probeCredential20028Single, restoreCredentialFor20028 } from "./kg20028Service";
import {
  contributionLoginSources, readGlobalContributionLoginMode, readLoginSettings,
  supportsClientContribution, supportsServerContribution, validateGlobalContributionLoginMode, writeGlobalContributionLoginMode,
} from "../../db/system/musicCredentialLoginSettingsStore";
import { normalizePagination, buildPaginatedList } from "../../utils/pagination";
import { validateCookie } from "./cookie";
import { resolveCredentialFingerprint, validateKgLiteCookie } from "./fingerprint";
import { isStoredCredentialSource, type CredentialSource } from "./pool";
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
  if (!isStoredCredentialSource(value)) throw new CredentialAdminError("不支持的托管音源");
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
function credentialCookie(source: CredentialSource, value: unknown) {
  const raw = cookie(value);
  if (source !== "kg-lite") return raw;
  try { return validateKgLiteCookie(raw); }
  catch (error) { throw new CredentialAdminError(error instanceof Error ? error.message : "酷狗概念版 Cookie 无效"); }
}

async function createCredential(store: MusicCredentialStore, input: Parameters<MusicCredentialStore["create"]>[0]) {
  try { return await store.create(input); }
  catch (error) {
    if (error instanceof Error && error.message === "LOGIN_DUPLICATE") {
      throw new CredentialAdminError("该音源下已保存这个账号，可在列表中替换 Cookie", 409);
    }
    throw error;
  }
}

export async function saveAdminLoginCredential(source: CredentialSource, rawCookie: string, accountId: string, body: unknown) {
  const input = record(body);
  const raw = credentialCookie(source, rawCookie);
  const accountFingerprint = resolveCredentialFingerprint(source, raw, accountId);
  if (!accountFingerprint) throw new CredentialAdminError("账号识别失败");
  const id = await createCredential(new MusicCredentialStore(getAppDb()), {
    source, cookie: raw, name: name(input.name), priority: priority(input.priority ?? 0),
    accountFingerprint, rejectDuplicate: true, enabled: false,
  });
  return { id };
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
export async function listAdminCredentials(query: Record<string, unknown>) {
  const { source: rawSource, origin: rawOrigin, loginMode: rawLoginMode, keyword: rawKeyword, status: rawStatus, enabled: rawEnabled } = query;
  const page = normalizePagination(query.offset, query.limit);
  const db = getAppDb();
  const origin = rawOrigin === "contributed" || rawOrigin === "admin" ? rawOrigin : "all";
  const platform=source(rawSource);
  const keyword = typeof rawKeyword === "string" ? rawKeyword.trim().slice(0, 128) : undefined;
  const status = rawStatus === "pending" || rawStatus === "healthy" || rawStatus === "cooldown" || rawStatus === "invalid" ? rawStatus : undefined;
  const enabled = rawEnabled === "1" ? 1 : rawEnabled === "0" ? 0 : undefined;
  const [allRows, authorizations] = await Promise.all([
    new MusicCredentialStore(db).list(platform, { keyword, status, enabled }),
    db.query<AuthorizationRow>("SELECT a.* FROM music_credential_authorizations a JOIN music_source_credentials m ON a.id=m.id WHERE m.source=?", [platform]),
  ]);
  const authById=new Map(authorizations.map(a=>[a.id,a]));
  const mode=rawLoginMode==="server_login"||rawLoginMode==="client_login"||rawLoginMode==="unknown"?rawLoginMode:"all";
  const byOrigin = origin === "contributed"
    ? allRows.filter(row => Boolean(row.submitted_by_user_id))
    : origin === "admin"
      ? allRows.filter(row => !row.submitted_by_user_id)
      : allRows;
  const filtered=byOrigin.filter(row=>mode==="all"||(authById.get(row.id)?.login_mode??"unknown")===mode);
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
    if (!row.submitted_by_user_id) return { ...row, contribution: null, authorization:publicAuthorization(authById.get(row.id)??null) };
    const meta = contribById.get(row.id);
    const owner = userById.get(row.submitted_by_user_id);
    return {
      ...row,
      authorization:publicAuthorization(authById.get(row.id)??null),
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
  const authorizationSummary=["server_login","client_login","unknown"].map(loginMode=>{
    const group=byOrigin.filter(row=>row.submitted_by_user_id&&(authById.get(row.id)?.login_mode??"unknown")===loginMode);
    const auth=group.flatMap(row=>{const a=authById.get(row.id);return a?[a]:[];});
    return {loginMode,total:group.length,confirmedInvalid:auth.filter(a=>a.first_invalid_at!==null).length,verified:auth.filter(a=>a.first_valid_at!==null).length,refreshSuccess:auth.reduce((n,a)=>n+Number(a.refresh_success_count),0),refreshFailure:auth.reduce((n,a)=>n+Number(a.refresh_failure_count),0)};
  });
  return {...buildPaginatedList(enriched, filtered.length, page.offset, page.limit),authorizationSummary};
}
export async function createAdminCredential(body: unknown) {
  const input = record(body);
  const store = new MusicCredentialStore(getAppDb());
  const platform = source(input.source);
  const id = await createCredential(store, { source: platform, name: name(input.name),
    cookie: credentialCookie(platform, input.legacy === undefined ? input.cookie : legacyCookie(input.legacy)),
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
  const account = await store.read(id), expected = revision(input.revision);
  if (!account || account.revision !== expected) throw new CredentialAdminError("账号已修改或不存在，请重新加载", 409);
  if (account.submitted_by_user_id) throw new CredentialAdminError("投稿账号请由本人更新凭据", 409);
  try {
    if (!await store.replaceCookie(id, expected, credentialCookie(account.source, input.cookie))) {
      throw new CredentialAdminError("账号已修改或不存在，请重新加载", 409);
    }
  } catch (error) {
    if (error instanceof Error && error.message === "LOGIN_ACCOUNT_MISMATCH") {
      throw new CredentialAdminError("新 Cookie 的账号与当前记录不同，请新增账号", 409);
    }
    throw error;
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
  try { config = validateCredentialSettings(body); }
  catch (error) { throw new CredentialAdminError(error instanceof Error ? error.message : "账号池策略或网易云参数无效"); }
  await writeCredentialSettings(getAppDb(), config);
  return config;
}

export async function checkAdminCredential20028(id: string, body: unknown) {
  const input = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : {};
  const db = getAppDb();
  const row = await new MusicCredentialStore(db).read(id);
  if (!row) throw new CredentialAdminError("账号不存在", 404);
  if (!isKg20028Source(row.source)) throw new CredentialAdminError("仅酷狗（KG）和酷狗概念版（KL）支持 20028 检查", 400);
  const settings = await readCredentialSettings(db);
  const presets = parseKg20028TestHashes(settings.kg20028TestHashes);
  const rawHash = typeof input.hash === "string" && input.hash.trim() ? input.hash.trim() : presets[0]!;
  try {
    return await probeCredential20028Single(db, id, rawHash);
  } catch (error) {
    throw new CredentialAdminError(error instanceof Error ? error.message : "20028 检查失败", 400);
  }
}

export async function disableAdminCredential20028(id: string, body: unknown, actor: string) {
  const input = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : {};
  const db = getAppDb();
  const row = await new MusicCredentialStore(db).read(id);
  if (!row) throw new CredentialAdminError("账号不存在", 404);
  if (!isKg20028Source(row.source)) throw new CredentialAdminError("仅酷狗（KG）和酷狗概念版（KL）支持此操作", 400);
  const reason = typeof input.reason === "string" && input.reason.trim()
    ? input.reason.trim().slice(0, 200)
    : "管理员排查确认 20028 错误，已短暂禁用";
  const hash = typeof input.hash === "string" && input.hash.trim() ? input.hash.trim().toUpperCase() : undefined;
  const result = await disableCredentialFor20028(db, id, {
    trigger: "admin_20028",
    actor,
    reason,
    detail: hash ? { hash } : undefined,
  });
  return {
    ...result,
    credential: await new MusicCredentialStore(db).read(id),
  };
}

export async function restoreAdminCredential20028(id: string, body: unknown, actor: string) {
  const input = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : {};
  const db = getAppDb();
  const row = await new MusicCredentialStore(db).read(id);
  if (!row) throw new CredentialAdminError("账号不存在", 404);
  if (!isKg20028Source(row.source)) throw new CredentialAdminError("仅酷狗（KG）和酷狗概念版（KL）支持此操作", 400);
  const reason = typeof input.reason === "string" && input.reason.trim()
    ? input.reason.trim().slice(0, 200)
    : "管理员排查确认正常，已解除 20028 禁用";
  const hash = typeof input.hash === "string" && input.hash.trim() ? input.hash.trim().toUpperCase() : undefined;
  try {
    const result = await restoreCredentialFor20028(db, id, {
      actor,
      reason,
      detail: hash ? { hash } : undefined,
    });
    return {
      ...result,
      credential: await new MusicCredentialStore(db).read(id),
    };
  } catch (error) {
    if (error instanceof Restore20028Error) {
      throw new CredentialAdminError(error.message, error.status);
    }
    throw error;
  }
}

export async function getAdminCredentialDiagnostic(id: string) {
  const db = getAppDb();
  const store = new MusicCredentialStore(db);
  const [saved, row] = await Promise.all([store.readDiagnostic(id), store.read(id)]);
  if (!saved || !row) throw new CredentialAdminError("账号不存在", 404);
  if (!isDiagnosticSource(saved.source)) throw new CredentialAdminError("该音源暂不支持账号检测");
  return {
    lastResult: saved.lastResult,
    device: await readKgCredentialDeviceSummary(db, id),
    authorization: publicAuthorization(await readCredentialAuthorization(db, id)),
    diagnosticSnapshot: {
      current: row.diagnostic_data_json ?? null,
      previous: row.prev_diagnostic_data_json ?? null,
      updatedAt: row.diagnostic_updated_at == null ? null : Number(row.diagnostic_updated_at),
    },
  };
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
  const outcome = await diagnoseCredential(row.source, mode, cookie, bootstrap, { onStep: step => steps.push(step), credential });
  const result: CredentialDiagnosticResult = { ...outcome, mode, checkedAt: Date.now() };
  if (!await store.saveDiagnostic(id, row.revision, result, steps)) throw new CredentialAdminError("账号已修改或删除，请重新检测", 409);
  return result;
}

async function buildContributionLoginModePreview(loginMode: Awaited<ReturnType<typeof readGlobalContributionLoginMode>>) {
  const db = getAppDb();
  const sources = await Promise.all(contributionLoginSources.map(async src => {
    const settings = await readLoginSettings(db, src);
    return {
      source: src,
      local: supportsClientContribution(loginMode.loginMode, src),
      remote: supportsServerContribution(settings, loginMode.loginMode),
      remoteConfigured: Boolean(settings.baseUrl && settings.clientContributionEnabled),
      sms: Boolean(settings.baseUrl && settings.sms),
    };
  }));
  return { ...loginMode, sources };
}

export async function getContributionLoginMode() {
  return buildContributionLoginModePreview(await readGlobalContributionLoginMode(getAppDb()));
}

export async function saveContributionLoginMode(body: unknown) {
  try { validateGlobalContributionLoginMode(body); } catch { throw new CredentialAdminError("萤火登录模式无效"); }
  const saved = await writeGlobalContributionLoginMode(getAppDb(), body);
  return buildContributionLoginModePreview(saved);
}
