import { fetchWithAuth, parseJson } from "./client";
import type { PaginatedListData } from "../types/config";
import type { TaskRow } from "./scheduledTasks";
export type CredentialSource = "kg" | "kg-lite" | "wy" | "qq" | "migu" | "fivesing" | "qianqian";
export type CredentialSettings = {
  kgMode: "round-robin" | "priority";
  kgLiteMode?: "round-robin" | "priority";
  wyMode: "round-robin" | "priority";
  qqMode: "round-robin" | "priority";
  miguMode: "round-robin" | "priority";
  fivesingMode: "round-robin" | "priority";
  qianqianMode: "round-robin" | "priority";
  wyOs: string;
  wyAppver: string;
  kg20028TestHashes?: string;
};
export interface CredentialContributionInfo {
  userId: string;
  username: string | null;
  displayName: string | null;
  reviewStatus: string | null;
  reviewMode: string | null;
  checkStatus: string | null;
  validUntil: number | null;
  nextCheckAt: number | null;
  checkedAt: number | null;
  checkFailures: number;
  manualDisabled: boolean;
  withdrawnAt: number | null;
  todayCount: number;
}
export type CredentialAuthorization={loginMode:"server_login"|"client_login"|"unknown";submissionSource:string;dfidOrigin:string;authorizedAt:number;firstValidAt:number|null;lastValidAt:number|null;firstInvalidAt:number|null;invalidReason:string|null;refreshSuccessCount:number;refreshFailureCount:number;lastRefreshAt:number|null;dfidChangeCount:number;autoSync:boolean;lastUpdateSource:string;observedValidMs:number|null};
export type CredentialAuthorizationSummary={loginMode:string;total:number;confirmedInvalid:number;verified:number;refreshSuccess:number;refreshFailure:number};
export interface CredentialDiagnosticSnapshotState {
  current: string | null;
  previous: string | null;
  updatedAt: number | null;
}
export interface CredentialRow {
  id: string; source: CredentialSource; name: string; enabled: number; status: string; priority: number; revision: number;
  request_count: number; success_count: number; failure_count: number; last_refresh_at: number | null; last_used_at: number | null;
  created_at: number;
  last_error?: string | null;
  submitted_by_user_id?: string | null;
  diagnostic_data_json?: string | null;
  prev_diagnostic_data_json?: string | null;
  diagnostic_updated_at?: number | null;
  authorization?:CredentialAuthorization|null;
  contribution?: CredentialContributionInfo | null;
}
const base = "/api/admin/music-credentials";
async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetchWithAuth(base + path, init);
  const result = await parseJson<T>(response);
  if (!response.ok || !result.success || result.data == null) throw new Error(result.msg || "音源凭据操作失败");
  return result.data;
}
export type CredentialFilters = {
  origin?: "contributed" | "admin";
  loginMode?: "server_login" | "client_login" | "unknown";
  keyword?: string;
  status?: string;
  enabled?: "1" | "0";
};
export function getCredentials(source: CredentialSource, offset: number, limit: number, signal?: AbortSignal, filters: CredentialFilters = {}) {
  const params = new URLSearchParams({ source, offset: String(offset), limit: String(limit) });
  for (const [key, value] of Object.entries(filters)) {
    if (value) params.set(key, value);
  }
  return request<PaginatedListData<CredentialRow> & { authorizationSummary?: CredentialAuthorizationSummary[] }>("?" + params, { signal });
}
export const getCredentialSettings = (signal?: AbortSignal) => request<CredentialSettings>("/settings", { signal });
export const saveCredentialSettings = (body: CredentialSettings) => request<CredentialSettings>("/settings", { method: "PUT", body: JSON.stringify(body) });
export const createCredential = (body: unknown) => request<CredentialRow>("", { method: "POST", body: JSON.stringify(body) });
export const updateCredential = (id: string, body: unknown) => request<CredentialRow>("/" + encodeURIComponent(id), { method: "PATCH", body: JSON.stringify(body) });
export const deleteCredential = (id: string) => request<{ deleted: boolean }>("/" + encodeURIComponent(id), { method: "DELETE" });
export const refreshCredential = (id: string) => request<RefreshTicket>("/" + encodeURIComponent(id) + "/refresh", { method: "POST" });

export const CREDENTIAL_TRANSFER_LIMIT = 20;
export const CREDENTIAL_TRANSFER_FILE_BYTES = 700 * 1024;
export type CredentialTransferStatus = "ready" | "imported" | "duplicate" | "contribution_conflict" | "multiple_matches" | "device_conflict"
  | "contributor_missing" | "contributor_conflict";
export type CredentialTransferResult = {
  exportedAt: number;
  entries: Array<{
    source: CredentialSource; name: string; priority: number; hasDevice: boolean; status: CredentialTransferStatus;
    origin: "admin" | "contributed";
    targetContributor: { id: string; username: string } | null;
  }>;
};
export type CredentialTransferExport = {
  bundle: { format: string; version: number; id: string; payload: string };
  transferKey: string;
  count: number;
};
export const exportCredentials = (ids: string[], signal?: AbortSignal) =>
  request<CredentialTransferExport>("/transfer/export", { method: "POST", body: JSON.stringify({ ids }), signal, cache: "no-store" });
export const previewCredentialImport = (bundle: unknown, transferKey: string, signal?: AbortSignal) =>
  request<CredentialTransferResult>("/transfer/preview", { method: "POST", body: JSON.stringify({ bundle, transferKey }), signal, cache: "no-store" });
export const importCredentials = (bundle: unknown, transferKey: string, expectedContributorIds: Array<string | null>, signal?: AbortSignal) =>
  request<CredentialTransferResult>("/transfer/import", { method: "POST",
    body: JSON.stringify({ bundle, transferKey, expectedContributorIds }), signal, cache: "no-store" });

export type CredentialRefreshBackfill = {
  created: number; invalid: number; unavailable: number; unsupported: number; skipped: number;
  nextCursor: string | null;
};
export const backfillCredentialRefreshTasks = (after?: string) =>
  request<CredentialRefreshBackfill>("/refresh-tasks/backfill" + (after ? "?after=" + encodeURIComponent(after) : ""), { method: "POST" });
export type CredentialRefreshTask = {
  task: TaskRow | null;
  defaults: Pick<TaskRow, "schedule_type" | "interval_ms" | "min_interval_ms" | "max_interval_ms">;
  credentialEnabled: boolean;
};
const credentialTaskPath = (id: string) => "/" + encodeURIComponent(id) + "/refresh-task";
export const getCredentialRefreshTask = (id: string, signal?: AbortSignal) =>
  request<CredentialRefreshTask>(credentialTaskPath(id), { signal });
export const saveCredentialRefreshTask = (id: string, body: unknown) =>
  request<TaskRow>(credentialTaskPath(id), { method: "PUT", body: JSON.stringify(body) });
export const replaceCredentialCookie = (id: string, body: unknown) => request<CredentialRow>("/" + encodeURIComponent(id) + "/cookie", { method: "PUT", body: JSON.stringify(body) });

export type CredentialDeviceSummary = {source:"kg"|"kg-lite";dfid?:string;maskedDfid:string;registeredAt:number;lastUsedAt:number;revision:number};
export type VipDetailStatus = "active" | "expired" | "inactive" | "unknown";
export interface VipDetailItem {
  label: string;
  status: VipDetailStatus;
  startAt?: number;
  expiresAt: number | null;
  rawExpire?: string | number | null;
  note?: string;
}
export type CredentialDiagnosticMode = "login" | "profile";
export interface CredentialDiagnosticResult {
  mode: CredentialDiagnosticMode;
  status: "valid" | "expired" | "invalid" | "partial" | "unavailable";
  message: string;
  checkedAt: number;
  httpStatus?: number;
  profile?: { accountId: string; nickname: string | null; avatarUrl: string | null; isVip: boolean | null; vipDetails?: VipDetailItem[] };
}
export const getCredentialDiagnostic = (id: string, signal?: AbortSignal) =>
  request<{ lastResult: CredentialDiagnosticResult | null; device?:CredentialDeviceSummary|null; authorization?:CredentialAuthorization|null; diagnosticSnapshot?: CredentialDiagnosticSnapshotState | null }>("/" + encodeURIComponent(id) + "/diagnostic", { signal });
export const runCredentialDiagnostic = (id: string, mode: CredentialDiagnosticMode, signal?: AbortSignal) =>
  request<CredentialDiagnosticResult>("/" + encodeURIComponent(id) + "/diagnostic", { method: "POST", body: JSON.stringify({ mode }), signal });
export interface CredentialDiagnosticStep { path: string; response: RefreshRawResponse | null; error?: string }
export const getCredentialDiagnosticResponse = (id: string, checkedAt: number, signal?: AbortSignal) =>
  request<{ steps: CredentialDiagnosticStep[] }>("/" + encodeURIComponent(id) + "/diagnostic/response?checkedAt=" + checkedAt, { signal, cache: "no-store" });

export interface Kg20028ProbeAttempt {
  credentialId: string;
  source: "kg" | "kg-lite";
  hash: string;
  requestUrl: string;
  method: "GET";
  quality: "128";
  durationMs: number;
  httpStatus: number | null;
  is20028: boolean;
  mediaUrl: string | null;
  body: unknown;
  rawBody: unknown;
  error: string | null;
  checkedAt: number;
}
export interface Disable20028Result {
  disabled: boolean;
  alreadyDisabled: boolean;
  notified: boolean;
  credential: CredentialRow | null;
}
export interface Restore20028Result {
  restored: boolean;
  alreadyNormal: boolean;
  credential: CredentialRow | null;
}
export const checkCredential20028 = (id: string, hash?: string, signal?: AbortSignal) =>
  request<Kg20028ProbeAttempt>("/" + encodeURIComponent(id) + "/check-20028", {
    method: "POST",
    body: JSON.stringify(hash ? { hash } : {}),
    signal,
    cache: "no-store",
  });
export const disableCredential20028 = (id: string, body?: { hash?: string; reason?: string }) =>
  request<Disable20028Result>("/" + encodeURIComponent(id) + "/disable-20028", {
    method: "POST",
    body: JSON.stringify(body ?? {}),
    cache: "no-store",
  });
export const restoreCredential20028 = (id: string, body?: { hash?: string; reason?: string }) =>
  request<Restore20028Result>("/" + encodeURIComponent(id) + "/restore-20028", {
    method: "POST",
    body: JSON.stringify(body ?? {}),
    cache: "no-store",
  });

export type SubmissionDiagnostic = {
  autoApproved?:boolean;
  loginStatus: Exclude<CredentialDiagnosticResult["status"], "partial">;
  loginMessage: string;
  membershipStatus: "passed" | "no_vip" | "expired" | "unknown";
  membershipReason?: string;
  accountId: string | null;
  vipExpiresAt: number | null;
  vipDetails: VipDetailItem[];
  durationMs: number;
  checkedAt: number;
  steps: { path: string; httpStatus: number | null; headers?: Record<string, string>; setCookies?: string[]; body: unknown; truncated: boolean; error?: string }[];
};
export const runSubmissionDiagnostic = (id: string, signal?: AbortSignal) =>
  request<SubmissionDiagnostic>("/submissions/" + encodeURIComponent(id) + "/diagnostic", { method: "POST", signal });

export interface RefreshRun {
  id: string; task_id: string; started_at: number; finished_at: number | null;
  outcome: string; reason: string | null; hasResponse: boolean;
}
export interface RefreshTicket { success: boolean; reason: string; taskId?: string; taskRevision?: number; runId?: string | null }
export interface RefreshRawResponse { status: number; headers: Record<string,string>; setCookies: string[]; body: string; truncated: boolean }
export const getCredentialCookie = (id: string, signal?: AbortSignal) => request<{cookie: string}>("/" + encodeURIComponent(id) + "/cookie", {signal, cache:"no-store"});
export const getRefreshHistory = (id: string, offset: number, limit: number, signal?: AbortSignal) =>
  request<PaginatedListData<RefreshRun>>("/" + encodeURIComponent(id) + "/refresh-history?offset=" + offset + "&limit=" + limit, {signal});
export const getRefreshStatus = (id: string, ticket: RefreshTicket, signal?: AbortSignal) => {
  const query = new URLSearchParams({taskId: ticket.taskId ?? "", taskRevision: String(ticket.taskRevision ?? 0)});
  if (ticket.runId) query.set("runId", ticket.runId);
  return request<{status: string; run: RefreshRun | null}>("/" + encodeURIComponent(id) + "/refresh-status?" + query, {signal});
};
export const getRefreshResponse = (id: string, runId: string, signal?: AbortSignal) =>
  request<RefreshRawResponse>("/" + encodeURIComponent(id) + "/refresh-history/" + encodeURIComponent(runId) + "/response", {signal, cache:"no-store"});

export type GrowthLevel={level:number;name:string;requiredGrowth:number};
export type GrowthSettings={levels:GrowthLevel[];currentRatioBps:number;pendingRatioBps:number|null;pendingEffectiveDay:string|null;nextEffectiveDay:string;recheckHour:number};
export type GrowthOverview={contributors:number;totalRequestCount:number;growthValue:number;pendingGrowthValue:number};
export type GrowthLog={credential_id:string;user_id:string;display_name?:string;username?:string;source:string;day_key:string;request_count:number;ratio_bps:number;settled_count:number;settled_growth_units:number;settled_at:number|null};
export type GrowthAudit={id:string;actor:string;before_json:string;after_json:string;created_at:number};
export const getGrowthSettings=()=>request<GrowthSettings>("/growth-settings");
export const saveGrowthSettings=(body:{ratioBps:number;levels:GrowthLevel[]})=>request<GrowthSettings>("/growth-settings",{method:"PUT",body:JSON.stringify(body)});
export const getGrowthOverview=()=>request<GrowthOverview>("/growth-overview");
export const getGrowthLogs=(q:URLSearchParams)=>request<PaginatedListData<GrowthLog>>("/growth-logs?"+q.toString());
export const getGrowthAudit=(page:number)=>request<PaginatedListData<GrowthAudit>>("/growth-audit?offset="+((page-1)*20)+"&limit=20");
export type PoolPolicy = {
  autoApprove: boolean; recheckEnabled: boolean; rewardsEnabled: boolean; autoSources: string[];
  recheckHour: number; retryMinutes: number;
  ratioBps: number; dailyMin: number | null; dailyCap: number | null;
  precheckCooldownSec: number; precheckDailyLimit: number;
};
export type PoolView = "submissions" | "validation-logs" | "reward-logs" | "contributors";
export type PoolRecord = {
  id?: string; credential_id?: string; user_id: string; username?: string | null; display_name?: string | null;
  source?: string; decision?: string; result?: string;
  reason?: string; trigger_type?: string; actor?: string; detail_json?: string | null;
  day_key?: string; eligible_count?: number; ratio_bps?: number;
  amount?: number; status?: string; error_code?: string; created_at?: number; updated_at?: number;
  became_at?: number; account_count?: number; active_account_count?: number; total_downloads_earned?: number;
  total_request_count?: number; growthValue?: number | null; level?: number | null;
};
export type ValidationLogDetail = PoolRecord & { detail?: Record<string, unknown> | null; upstreamSteps?: {path: string; response: {status:number;headers:Record<string,string>;setCookies:string[];body:string;truncated:boolean}|null;error?:string}[] | null; upstreamError?:string };
export type PoolTaskRun = { id: string; task_id: string; started_at: number; finished_at: number | null; outcome: string; detail_json: string | null };
export type PoolTaskItem = {
  id: string; type: string; name: string; enabled: boolean; status: string;
  lastRunAt: number | null; nextRunAt: number | null; updatedAt: number; runs: PoolTaskRun[];
};
export const getPoolPolicy = () => request<PoolPolicy>("/pool-settings");
export const savePoolPolicy = (body: PoolPolicy) => request<PoolPolicy>("/pool-settings", {method:"PUT",body:JSON.stringify(body)});
export const getPoolRecords = (view: PoolView, query: URLSearchParams) => request<PaginatedListData<PoolRecord>>("/"+view+"?"+query.toString());
export const getValidationLogDetail = (id: string) => request<ValidationLogDetail>("/validation-logs/" + encodeURIComponent(id));
export const getPoolTasks = () => request<{ list: PoolTaskItem[] }>("/pool-tasks");
export const runPoolTask = (kind: "check" | "growth") => request<{ queued: boolean; message: string; taskId: string }>("/pool-tasks/" + kind + "/run", { method: "POST" });
export const reviewPoolSubmission = (id: string, decision: "approved" | "rejected", reason: string) =>
  request<unknown>("/submissions/"+encodeURIComponent(id)+"/review",{method:"POST",body:JSON.stringify({decision,reason})});
export const retryPoolReward = (id: string, day: string) =>
  request<unknown>("/reward-logs/"+encodeURIComponent(id)+"/"+encodeURIComponent(day)+"/retry",{method:"POST"});
export const recheckPoolCredential = (id: string, resume = false) =>
  request<{status:string;reason?:string}>("/"+encodeURIComponent(id)+"/validate",{method:"POST",body:JSON.stringify({resume})});

export type LoginSource = "kg" | "wy" | "qq";
export type SmsAccountCandidate = { userid: string; nickname: string };
export type SourceLogin = { sessionId:string; source:LoginSource; method:"qr"|"sms"; state:string; expiresAt:number; qrImage?:string; candidates?:SmsAccountCandidate[]; accountHint?:string; savedId?:string };
export const getSourceLoginCapabilities = () => request<Array<{source:LoginSource;qr:boolean;sms:boolean}>>("/login/capabilities");
const loginPath=(id:string)=>"/login/sessions/"+encodeURIComponent(id);
export const startSourceLogin=(source:LoginSource,method:"qr"|"sms")=>request<SourceLogin>("/login/sessions",{method:"POST",body:JSON.stringify({source,method})});
export const pollSourceLogin=(id:string,signal?:AbortSignal)=>request<SourceLogin>(loginPath(id),{signal,cache:"no-store"});
export const sendSourceLoginSms=(id:string,phone:string)=>request<SourceLogin>(loginPath(id)+"/sms/send",{method:"POST",body:JSON.stringify({phone})});
export const verifySourceLoginSms=(id:string,code:string,selectedUserid?:string)=>request<SourceLogin>(loginPath(id)+"/sms/verify",{method:"POST",body:JSON.stringify(selectedUserid?{code,selectedUserid}:{code})});
export const commitSourceLogin=(id:string,name:string,priority:number)=>request<{id:string}>(loginPath(id)+"/commit",{method:"POST",body:JSON.stringify({name,priority})});
export const cancelSourceLogin=(id:string)=>request<{canceled:boolean}>(loginPath(id),{method:"DELETE"});

export type SourceLoginSettings = { baseUrl: string; sms: boolean; clientContributionEnabled?: boolean; loginMode?:"server_login"|"client_login"|"both"; defaultLoginMode?:"server_login"|"client_login" };
export const getSourceLoginSettings = (source: LoginSource) => request<SourceLoginSettings>("/login/settings/" + source);
export const saveSourceLoginSettings = (source: LoginSource, settings: SourceLoginSettings) => request<SourceLoginSettings>("/login/settings/" + source, {method:"PUT",body:JSON.stringify(settings)});

export type KgLiteLoginSettings = SourceLoginSettings;
export type KgLiteLoginStep = { path: string; status: number | null; setCookies: string[]; json: string | null; error?: string };
export type KgLiteLoginSnapshot = {
  sessionId: string;
  method: "qr" | "sms";
  state: "WAIT_SCAN" | "WAIT_CONFIRM" | "SMS_SENT" | "SELECT_ACCOUNT" | "RESULT" | "EXPIRED" | "FAILED";
  expiresAt: number;
  steps: KgLiteLoginStep[];
  cookie: string;
  qrImage?: string;
  candidates?: SmsAccountCandidate[];
  canSave?: boolean;
  accountHint?: string;
};
const kgLiteLoginPath = "/kg-lite/login";
const kgLiteLoginSessionPath = (id: string) => kgLiteLoginPath + "/sessions/" + encodeURIComponent(id);
export const getKgLiteLoginSettings = (signal?: AbortSignal) =>
  request<KgLiteLoginSettings>(kgLiteLoginPath + "/settings", { signal, cache: "no-store" });
export const saveKgLiteLoginSettings = (settings: KgLiteLoginSettings) =>
  request<KgLiteLoginSettings>(kgLiteLoginPath + "/settings", { method: "PUT", body: JSON.stringify(settings), cache: "no-store" });
export const startKgLiteLogin = (input: { method: "qr" } | { method: "sms"; phone: string }) =>
  request<KgLiteLoginSnapshot>(kgLiteLoginPath + "/sessions", { method: "POST", body: JSON.stringify(input), cache: "no-store" });
export const checkKgLiteLogin = (id: string, signal?: AbortSignal) =>
  request<KgLiteLoginSnapshot>(kgLiteLoginSessionPath(id) + "/qr/check", { method: "POST", signal, cache: "no-store" });
export const verifyKgLiteLogin = (id: string, code: string, selectedUserid?: string) =>
  request<KgLiteLoginSnapshot>(kgLiteLoginSessionPath(id) + "/sms/verify", {
    method: "POST",
    body: JSON.stringify(selectedUserid ? { code, selectedUserid } : { code }),
    cache: "no-store",
  });
export const commitKgLiteLogin = (id: string, name: string, priority: number) =>
  request<{ id: string }>(kgLiteLoginSessionPath(id) + "/commit", { method: "POST", body: JSON.stringify({ name, priority }), cache: "no-store" });
export const cancelKgLiteLogin = (id: string) =>
  request<{ canceled: boolean }>(kgLiteLoginSessionPath(id), { method: "DELETE", cache: "no-store" });

export type RewardBatchMode = "today" | "yesterday" | "history";
export type RewardBatchRow = PoolRecord & { alreadySettled: boolean };
export type RewardBatch = { list: RewardBatchRow[]; hasMore: boolean; token: string; date: string | null; totalAmount: number; rewardsEnabled: boolean };
export const previewPoolRewards = (mode: RewardBatchMode) => request<RewardBatch>("/reward-logs/preview", {method:"POST",body:JSON.stringify({mode})});
export const grantHistoricalPoolRewards = (token: string) => request<RewardBatch>("/reward-logs/backfill", {method:"POST",body:JSON.stringify({mode:"history",token})});
export type FireflyActivitySettings = {
  revision:number; leaderboardEnabled:boolean; leaderboardLimit:number; maskNickname:boolean;
  maskAvatar:boolean; maskRewardCount:boolean; includeHistorical:boolean; showRankGap:boolean;
  rulesText:string; consentText:string; variables?:Record<string,string>;
};
export const getFireflyActivitySettings = () => request<FireflyActivitySettings>("/activity-settings");
export const saveFireflyActivitySettings = (body:FireflyActivitySettings) => request<FireflyActivitySettings>("/activity-settings",{method:"PUT",body:JSON.stringify(body)});
export type GlobalContributionLoginMode = "both" | "client_login" | "server_login" | "disabled";
export type ContributionLoginModePreviewSource = {
  source: "kg" | "kg-lite" | "wy" | "qq";
  local: boolean;
  remote: boolean;
  remoteConfigured: boolean;
  sms: boolean;
};
export type ContributionLoginModeInfo = {
  loginMode: GlobalContributionLoginMode;
  explicit: boolean;
  sources: ContributionLoginModePreviewSource[];
};
export const getContributionLoginMode = (signal?: AbortSignal) =>
  request<ContributionLoginModeInfo>("/contribution/login-mode", { signal });
export const saveContributionLoginMode = (loginMode: GlobalContributionLoginMode) =>
  request<ContributionLoginModeInfo>("/contribution/login-mode", { method: "PUT", body: JSON.stringify({ loginMode }) });
