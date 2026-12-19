import { randomUUID } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { readAppConfigWithDb } from "../../db/system/systemConfigStore";
import type { DbClient, DbTransaction } from "../../db/core/types";
import { addContributionValidationLog, forUpdate, readContribution } from "../../db/musicContributionStore";
import { lockContributionUser, syncContributorCounts } from "../../db/musicContributorStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { beijingDay, nextContributionPatrolAt, readContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { parseKg20028TestHashes, readCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { buildMusicLinkTarget, objectValue } from "../musicLinks/adapter";
import { buildKgLiteLinkTarget, extractKgLiteMediaUrl } from "../musicLinks/kgLiteProtocol";
import { publicProxyBody, requestProxyJson } from "../musicProxy/request";
import { sendTemplatedNotification } from "../notificationService";
import { pauseBoundRefreshTask, syncBoundRefreshTask } from "./credentialRefreshSchedule";
import { ensureKgCredentialDevice } from "./kgCredentialDevice";
import type { CredentialSource } from "./pool";

const HASH_PATTERN = /^[a-f0-9]{32}$/i;
const APPEAL_COOLDOWN_MS = 15_000;
const asyncDisablingIds = new Set<string>();

export type Kg20028Source = "kg" | "kg-lite";

export function isKg20028Source(source: string): source is Kg20028Source {
  return source === "kg" || source === "kg-lite";
}

export function is20028Response(body: unknown): boolean {
  const root = objectValue(body);
  const check = (obj: Record<string, unknown>) => {
    const errcode = obj.errcode;
    const errorCode = obj.error_code;
    return (errcode != null && errcode !== "" && Number(errcode) === 20028)
      || (errorCode != null && errorCode !== "" && Number(errorCode) === 20028);
  };
  if (check(root)) return true;
  if (root.data && typeof root.data === "object" && !Array.isArray(root.data)) {
    return check(objectValue(root.data));
  }
  return false;
}

function extractProbeMediaUrl(source: Kg20028Source, body: unknown): string | null {
  if (source === "kg-lite") return extractKgLiteMediaUrl(body) ?? null;
  const root = objectValue(body);
  if (Number(root.error_code ?? 0) !== 0 || Number(root.errcode ?? 0) !== 0) return null;
  const nested = objectValue(root.data);
  const first = (value: unknown): string | null => {
    if (typeof value === "string" && value.trim()) return value.trim();
    if (Array.isArray(value)) {
      const found = value.find((item): item is string => typeof item === "string" && Boolean(item.trim()));
      return found ? found.trim() : null;
    }
    return null;
  };
  return first(nested.url) ?? first(nested.backupUrl) ?? first(root.url) ?? first(root.backupUrl);
}

export type Kg20028ProbeAttempt = {
  credentialId: string;
  source: Kg20028Source;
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
};

export type Kg20028CheckOutcome = {
  status: "passed" | "error_20028" | "unknown";
  reason: string;
  attempts: Kg20028ProbeAttempt[];
};

export async function probeCredential20028Single(
  db: DbClient,
  credentialId: string,
  rawHash: string,
  options: { fetcher?: typeof fetch; signal?: AbortSignal } = {},
): Promise<Kg20028ProbeAttempt> {
  const hash = rawHash.trim();
  if (!HASH_PATTERN.test(hash)) {
    throw new Error("歌曲 Hash 必须为 32 位十六进制字符串");
  }
  const store = new MusicCredentialStore(db);
  const secret = await store.readSecret(credentialId);
  if (!secret) throw new Error("凭据不存在");
  if (!isKg20028Source(secret.row.source)) throw new Error("仅酷狗（KG）和酷狗概念版（KL）支持 20028 检查");
  const source = secret.row.source;
  const { bootstrap } = await readAppConfigWithDb(db);
  const signing = bootstrap.gatewaySign;
  if (!signing?.secret) throw new Error("音源网关签名未配置");

  const baseTarget = source === "kg-lite"
    ? buildKgLiteLinkTarget({ source: "kg-lite", variant: "quality", id: hash.toLowerCase(), value: "128" }, bootstrap)
    : buildMusicLinkTarget({ source: "kg", variant: "quality", id: hash.toLowerCase(), value: "128" }, bootstrap);
  const registrationBase = new URL("../", baseTarget.url);
  const started = Date.now();
  try {
    const device = await ensureKgCredentialDevice(db, secret, registrationBase, signing, options.fetcher, options.signal);
    const targetUrl = new URL(baseTarget.url.href);
    targetUrl.searchParams.set("timestamp", String(Date.now()));
    targetUrl.searchParams.delete("dfid");
    if (source === "kg" && device.dfid) targetUrl.searchParams.set("dfid", device.dfid);

    const reply = await requestProxyJson(targetUrl, signing, {
      method: "GET",
      bypassCache: true,
      cookie: device.cookie,
      fetcher: options.fetcher,
      signal: options.signal,
    });
    const cleanBody = publicProxyBody(reply.body);
    const detected = is20028Response(reply.body) || is20028Response(cleanBody);
    const mediaUrl = reply.status >= 200 && reply.status < 300 ? extractProbeMediaUrl(source, cleanBody) : null;
    return {
      credentialId,
      source,
      hash: hash.toUpperCase(),
      requestUrl: targetUrl.href,
      method: "GET",
      quality: "128",
      durationMs: Date.now() - started,
      httpStatus: reply.status,
      is20028: detected,
      mediaUrl,
      body: cleanBody,
      rawBody: reply.body,
      error: null,
      checkedAt: Date.now(),
    };
  } catch (error) {
    return {
      credentialId,
      source,
      hash: hash.toUpperCase(),
      requestUrl: baseTarget.url.href,
      method: "GET",
      quality: "128",
      durationMs: Date.now() - started,
      httpStatus: null,
      is20028: false,
      mediaUrl: null,
      body: null,
      rawBody: null,
      error: error instanceof Error ? error.message : "上游取链测试失败",
      checkedAt: Date.now(),
    };
  }
}

function isAttemptIndeterminate(attempt: Kg20028ProbeAttempt): boolean {
  if (attempt.is20028) return false;
  if (attempt.error) return true;
  if (attempt.httpStatus == null) return true;
  return attempt.httpStatus === 429 || attempt.httpStatus >= 500;
}

/**
 * 20028 检查流程：原则上测试第 1 个内置 Hash；若第 1 个返回 20028 且配置了第 2 个 Hash，则追加测试第 2 个。
 */
export async function runCredential20028Check(
  db: DbClient,
  credentialId: string,
  options: { fetcher?: typeof fetch; signal?: AbortSignal; hashes?: string[] } = {},
): Promise<Kg20028CheckOutcome> {
  const hashes = options.hashes?.length
    ? options.hashes
    : parseKg20028TestHashes((await readCredentialSettings(db)).kg20028TestHashes);
  const attempts: Kg20028ProbeAttempt[] = [];
  const first = await probeCredential20028Single(db, credentialId, hashes[0]!, options);
  attempts.push(first);
  if (isAttemptIndeterminate(first)) {
    return { status: "unknown", reason: first.error || `20028 检查上游返回 HTTP ${first.httpStatus}`, attempts };
  }
  if (!first.is20028) {
    return { status: "passed", reason: "20028 取链检查通过", attempts };
  }
  if (hashes.length >= 2) {
    const second = await probeCredential20028Single(db, credentialId, hashes[1]!, options);
    attempts.push(second);
    if (isAttemptIndeterminate(second)) {
      return { status: "unknown", reason: second.error || `20028 二次检查上游返回 HTTP ${second.httpStatus}`, attempts };
    }
    if (!second.is20028) {
      return { status: "passed", reason: "第二次 Hash 检查未出现 20028，判定正常", attempts };
    }
    return { status: "error_20028", reason: "连续两次取链测试均返回 20028 错误", attempts };
  }
  return { status: "error_20028", reason: "取链测试返回 20028 错误", attempts };
}

export async function disableCredentialFor20028InTx(
  tx: DbTransaction,
  credentialId: string,
  options: {
    trigger: "admin_20028" | "scheduled" | "runtime_20028";
    actor?: string;
    reason?: string;
    detail?: Record<string, unknown>;
    now?: number;
  },
): Promise<{ disabled: boolean; alreadyDisabled: boolean; notified: boolean }> {
  const now = options.now ?? Date.now();
  const initial = await tx.queryOne<{
    id: string;
    source: CredentialSource;
    enabled: number;
    revision: number;
    last_error: string | null;
    submitted_by_user_id: string | null;
  }>("SELECT id,source,enabled,revision,last_error,submitted_by_user_id FROM music_source_credentials WHERE id=?", [credentialId]);
  if (!initial || !isKg20028Source(initial.source)) {
    return { disabled: false, alreadyDisabled: false, notified: false };
  }
  const userId = initial.submitted_by_user_id;
  if (userId) {
    await lockContributionUser(tx, userId);
  }
  const current = await tx.queryOne<{
    id: string;
    source: CredentialSource;
    enabled: number;
    revision: number;
    last_error: string | null;
    submitted_by_user_id: string | null;
  }>("SELECT id,source,enabled,revision,last_error,submitted_by_user_id FROM music_source_credentials WHERE id=?" + forUpdate(tx), [credentialId]);
  if (!current || !isKg20028Source(current.source)) {
    return { disabled: false, alreadyDisabled: false, notified: false };
  }
  if (!current.enabled && current.last_error === "error_20028") {
    return { disabled: false, alreadyDisabled: true, notified: false };
  }
  if (options.trigger === "runtime_20028" && !current.enabled) {
    return { disabled: false, alreadyDisabled: true, notified: false };
  }

  const nextRevision = Number(current.revision) + 1;
  const reason = options.reason || "触发 20028 错误，已短暂禁用";
  await tx.execute(
    "UPDATE music_source_credentials SET enabled=0,last_error='error_20028',revision=?,updated_at=? WHERE id=?",
    [nextRevision, now, credentialId],
  );
  await pauseBoundRefreshTask(tx, credentialId);
  await tx.execute(
    "INSERT INTO music_source_credential_logs(id,credential_id,source,event,result,summary,created_at) VALUES(?,?,?,?,?,?,?)",
    [randomUUID(), credentialId, current.source, "status", "failure", reason.slice(0, 255), now],
  );

  let notified = false;
  if (userId) {
    const state = await readContribution(tx, credentialId);
    if (state && state.withdrawn_at == null) {
      await tx.execute(
        "UPDATE music_credential_contributions SET check_status='error_20028',next_check_at=NULL,checked_at=?,check_failures=0,updated_at=? WHERE credential_id=?",
        [now, now, credentialId],
      );
    }
    await addContributionValidationLog(tx, {
      credentialId,
      userId,
      source: current.source,
      trigger: options.trigger,
      result: "error_20028",
      reason,
      actor: options.actor,
      detail: { ...(options.detail ?? {}), disabled: true, error20028: true },
      now,
    });
    await syncContributorCounts(tx, userId, now, false);
    const sendResult = await sendTemplatedNotification({
      userId,
      templateCode: "firefly_credential_20028",
      dedupeKey: `firefly-20028:${credentialId}:${beijingDay(now)}:${nextRevision}`,
      variables: {
        source: current.source.toUpperCase(),
        credentialId,
        reason: "请求发生了错误，请重新登录。",
      },
      db: tx,
    }).catch(() => ({ sent: false }));
    notified = Boolean(sendResult?.sent);
  }

  return { disabled: true, alreadyDisabled: false, notified };
}

export function disableCredentialFor20028(
  db: DbClient,
  credentialId: string,
  options: {
    trigger: "admin_20028" | "scheduled" | "runtime_20028";
    actor?: string;
    reason?: string;
    detail?: Record<string, unknown>;
    now?: number;
  },
) {
  return db.transaction(tx => disableCredentialFor20028InTx(tx, credentialId, options));
}

/** 取链运行时命中 20028 后异步触发：幂等禁用并向投稿者发送站内通知（自建不发通知）。 */
export function triggerAsync20028Disable(db: DbClient, credentialId: string, source: CredentialSource, rawBody?: unknown): void {
  if (!isKg20028Source(source) || asyncDisablingIds.has(credentialId)) return;
  asyncDisablingIds.add(credentialId);
  void disableCredentialFor20028(db, credentialId, {
    trigger: "runtime_20028",
    reason: "取链响应触发 20028 错误，已自动短暂禁用",
    detail: rawBody !== undefined ? { response: publicProxyBody(rawBody) } : undefined,
  }).catch(() => {
    console.warn("[music-credentials] 异步处理 20028 禁用通知失败", { credentialId, source });
  }).finally(() => {
    asyncDisablingIds.delete(credentialId);
  });
}

export class Appeal20028Error extends Error {
  constructor(message: string, public readonly status = 400) {
    super(message);
  }
}

export type Appeal20028Result = {
  passed: boolean;
  enabled: boolean;
  status: "passed" | "already_enabled" | "error_20028" | "unknown";
  message: string;
  checkedAt: number;
};

export async function appealCredential20028(
  userId: string,
  credentialId: string,
  options: { db?: DbClient; fetcher?: typeof fetch; signal?: AbortSignal } = {},
): Promise<Appeal20028Result> {
  const db = options.db ?? getAppDb();
  const store = new MusicCredentialStore(db);
  const secret = await store.readSecret(credentialId);
  if (!secret || secret.row.submitted_by_user_id !== userId) {
    throw new Appeal20028Error("投稿凭据不存在", 404);
  }
  const { row, cookie } = secret;
  if (!isKg20028Source(row.source)) {
    throw new Appeal20028Error("该音源不支持 20028 申诉恢复", 400);
  }
  const state = await readContribution(db, credentialId);
  if (!state || state.withdrawn_at != null) {
    throw new Appeal20028Error("该投稿已撤回，请重新登录后提交", 409);
  }
  if (state.manual_disabled) {
    throw new Appeal20028Error("该账号已由管理员手动停用，请联系作者处理", 403);
  }
  if (state.review_status !== "approved") {
    throw new Appeal20028Error("该投稿尚未审核通过", 409);
  }
  if (row.enabled) {
    return {
      passed: true,
      enabled: true,
      status: "already_enabled",
      message: "该凭据当前已处于启用状态",
      checkedAt: Date.now(),
    };
  }
  if (row.last_error !== "error_20028" && state.check_status !== "error_20028") {
    throw new Appeal20028Error("当前账号不是因 20028 错误停用，请重新登录更新凭据", 409);
  }

  const now = Date.now();
  const recent = await db.queryOne<{ latest: number | null }>(
    "SELECT MAX(created_at) latest FROM music_credential_validation_logs WHERE credential_id=? AND trigger_type='appeal_20028' AND created_at>=?",
    [credentialId, now - APPEAL_COOLDOWN_MS],
  );
  if (recent?.latest && now - Number(recent.latest) < APPEAL_COOLDOWN_MS) {
    throw new Appeal20028Error("操作太频繁，请稍等片刻再试", 429);
  }

  const check = await runCredential20028Check(db, credentialId, { fetcher: options.fetcher, signal: options.signal });
  const checkedAt = Date.now();
  const attemptSummaries = check.attempts.map(a => ({
    hash: a.hash,
    httpStatus: a.httpStatus,
    is20028: a.is20028,
    durationMs: a.durationMs,
    error: a.error,
  }));

  if (check.status !== "passed") {
    await addContributionValidationLog(db, {
      credentialId,
      userId,
      source: row.source,
      trigger: "appeal_20028",
      result: check.status,
      reason: "投稿者申诉验证未通过：" + check.reason,
      detail: { attempts: attemptSummaries },
      now: checkedAt,
    });
    return {
      passed: false,
      enabled: false,
      status: check.status,
      message: "验证失败，请稍等一两分钟再试，或者撤回后重新登录",
      checkedAt,
    };
  }

  const policy = await readContributionPolicy(db);
  const restored = await db.transaction(async tx => {
    if (!await lockContributionUser(tx, userId)) return false;
    const current = await tx.queryOne<{ revision: number; enabled: number }>(
      "SELECT revision,enabled FROM music_source_credentials WHERE id=? AND submitted_by_user_id=?" + forUpdate(tx),
      [credentialId, userId],
    );
    if (!current || Number(current.revision) !== Number(row.revision)) return false;
    const latestState = await readContribution(tx, credentialId);
    if (!latestState || latestState.withdrawn_at != null || latestState.manual_disabled || latestState.review_status !== "approved") {
      return false;
    }
    await tx.execute(
      "UPDATE music_source_credentials SET enabled=1,status='healthy',cooldown_until=NULL,last_error=NULL,revision=revision+1,updated_at=? WHERE id=?",
      [checkedAt, credentialId],
    );
    await tx.execute(
      "UPDATE music_credential_contributions SET check_status='passed',next_check_at=?,checked_at=?,check_failures=0,updated_at=? WHERE credential_id=?",
      [nextContributionPatrolAt(checkedAt, policy.recheckHour), checkedAt, checkedAt, credentialId],
    );
    await tx.execute(
      "INSERT INTO music_source_credential_logs(id,credential_id,source,event,result,summary,created_at) VALUES(?,?,?,?,?,?,?)",
      [randomUUID(), credentialId, row.source, "status", "success", "投稿者申诉 20028 校验通过，已恢复启用", checkedAt],
    );
    await addContributionValidationLog(tx, {
      credentialId,
      userId,
      source: row.source,
      trigger: "appeal_20028",
      result: "passed",
      reason: "投稿者申诉 20028 校验通过，已恢复启用",
      detail: { attempts: attemptSummaries, finalAction: "re_enabled_by_appeal" },
      now: checkedAt,
    });
    await syncBoundRefreshTask(tx, { ...row, enabled: 1 }, cookie, { create: true });
    await syncContributorCounts(tx, userId, checkedAt, true);
    return true;
  });

  if (!restored) {
    throw new Appeal20028Error("账号状态已变更，请刷新后重试", 409);
  }
  return {
    passed: true,
    enabled: true,
    status: "passed",
    message: "验证通过，凭据已恢复启用",
    checkedAt,
  };
}
