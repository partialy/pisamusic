import { randomUUID } from "node:crypto";
import type { DbClient, DbTransaction } from "../../db/core/types";
import { addContributionValidationLog, forUpdate, readContribution } from "../../db/musicContributionStore";
import { lockContributionUser, readContributorIdentity, syncContributorCounts } from "../../db/musicContributorStore";
import { beijingDay } from "../../db/system/credentialContributionPolicyStore";
import { objectValue } from "../musicLinks/adapter";
import { publicProxyBody } from "../musicProxy/request";
import { sendTemplatedNotification } from "../notificationService";
import { pauseBoundRefreshTask } from "./credentialRefreshSchedule";
import { is20028Response, isKg20028Source } from "./kg20028Service";
import type { CredentialSource } from "./pool";

export type KgRuntimeInvalidCode = "error_20017" | "http_502";

const KNOWN_NON_ACCOUNT_KG_ERROR_CODES = new Set([35104, 20010]);
const asyncDisablingInvalidIds = new Set<string>();

function readNumericCode(value: unknown): number | null {
  if (value === null || value === undefined || value === "") return null;
  const num = Number(value);
  return Number.isFinite(num) ? num : null;
}

function collectBodyCodes(body: unknown): number[] {
  const root = objectValue(body);
  const nested = root.data && typeof root.data === "object" && !Array.isArray(root.data) ? objectValue(root.data) : null;
  const codes: number[] = [];
  for (const obj of nested ? [root, nested] : [root]) {
    const errcode = readNumericCode(obj.errcode);
    if (errcode !== null) codes.push(errcode);
    const errorCode = readNumericCode(obj.error_code);
    if (errorCode !== null) codes.push(errorCode);
  }
  return codes;
}

export function is20017Response(body: unknown): boolean {
  return collectBodyCodes(body).includes(20017);
}

/** 方案 A：排除已知非账号业务错误（歌曲不存在、参数/元数据无效、付费数字专辑等），避免误杀凭据。 */
export function isKnownNonAccountKg502(body: unknown): boolean {
  const root = objectValue(body);
  if (collectBodyCodes(body).some(code => KNOWN_NON_ACCOUNT_KG_ERROR_CODES.has(code))) return true;
  if (readNumericCode(root.status) === 3) return true;
  const tracker = objectValue(root.tracker_through);
  if (readNumericCode(tracker.musicpack_advance) === 1) return true;
  return false;
}

export function detectKgRuntimeInvalidReason(
  source: CredentialSource,
  httpStatus: number,
  body: unknown,
): KgRuntimeInvalidCode | null {
  if (!isKg20028Source(source)) return null;
  if (is20028Response(body)) return null;
  if (is20017Response(body)) return "error_20017";
  if (httpStatus === 502 && !isKnownNonAccountKg502(body)) return "http_502";
  return null;
}

export async function disableKgCredentialForRuntimeInvalidInTx(
  tx: DbTransaction,
  credentialId: string,
  options: {
    code: KgRuntimeInvalidCode;
    httpStatus?: number;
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
    submitted_by_user_id: string | null;
  }>("SELECT id,source,enabled,revision,submitted_by_user_id FROM music_source_credentials WHERE id=?", [credentialId]);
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
    submitted_by_user_id: string | null;
  }>("SELECT id,source,enabled,revision,submitted_by_user_id FROM music_source_credentials WHERE id=?" + forUpdate(tx), [credentialId]);
  if (!current || !isKg20028Source(current.source)) {
    return { disabled: false, alreadyDisabled: false, notified: false };
  }
  if (!current.enabled) {
    return { disabled: false, alreadyDisabled: true, notified: false };
  }

  const nextRevision = Number(current.revision) + 1;
  const reason = options.reason || (
    options.code === "error_20017"
      ? "取链响应返回 20017 错误，凭据已失效并自动停用"
      : "取链响应返回 HTTP 502，凭据已失效并自动停用"
  );
  await tx.execute(
    "UPDATE music_source_credentials SET enabled=0,status='invalid',cooldown_until=NULL,last_error=?,revision=?,updated_at=? WHERE id=?",
    [options.code, nextRevision, now, credentialId],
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
        "UPDATE music_credential_contributions SET check_status='expired',next_check_at=NULL,checked_at=?,check_failures=0,updated_at=? WHERE credential_id=?",
        [now, now, credentialId],
      );
    }
    await addContributionValidationLog(tx, {
      credentialId,
      userId,
      source: current.source,
      trigger: "runtime_invalid",
      result: "expired",
      reason,
      detail: {
        ...(options.detail ?? {}),
        disabled: true,
        runtimeInvalidCode: options.code,
        ...(options.httpStatus != null ? { httpStatus: options.httpStatus } : {}),
      },
      now,
    });
    await syncContributorCounts(tx, userId, now, false);
    const stillContributor = await readContributorIdentity(tx, userId, now);
    const notifyReason = stillContributor
      ? "您的投稿已失效或凭据异常，该账号已自动停用，请尽快前往三方账号更新（您仍有其他有效投稿账号，投稿人身份保持有效）。"
      : "您的投稿已失效或凭据异常，该账号已自动停用，您的投稿人身份已失效，请尽快前往三方账号更新。";
    const sendResult = await sendTemplatedNotification({
      userId,
      templateCode: "firefly_credential_disabled",
      dedupeKey: `firefly-disable:${credentialId}:${beijingDay(now)}:${nextRevision}`,
      variables: {
        source: current.source.toUpperCase(),
        reason: notifyReason,
      },
      db: tx,
    }).catch(() => ({ sent: false }));
    notified = Boolean(sendResult?.sent);
  }

  return { disabled: true, alreadyDisabled: false, notified };
}

export function disableKgCredentialForRuntimeInvalid(
  db: DbClient,
  credentialId: string,
  options: {
    code: KgRuntimeInvalidCode;
    httpStatus?: number;
    reason?: string;
    detail?: Record<string, unknown>;
    now?: number;
  },
) {
  return db.transaction(tx => disableKgCredentialForRuntimeInvalidInTx(tx, credentialId, options));
}

/** KG / KL 取链运行时命中 20017 或判定为凭据失效的 HTTP 502 后异步触发：幂等停用并向投稿者发送新版站内通知（自建不发通知）。 */
export function triggerAsyncKgRuntimeInvalidDisable(
  db: DbClient,
  credentialId: string,
  source: CredentialSource,
  code: KgRuntimeInvalidCode,
  httpStatus?: number,
  rawBody?: unknown,
): void {
  if (!isKg20028Source(source) || asyncDisablingInvalidIds.has(credentialId)) return;
  asyncDisablingInvalidIds.add(credentialId);
  void disableKgCredentialForRuntimeInvalid(db, credentialId, {
    code,
    httpStatus,
    detail: rawBody !== undefined ? { response: publicProxyBody(rawBody) } : undefined,
  }).catch(() => {
    console.warn("[music-credentials] 异步处理 KG/KL 取链失效禁用通知失败", { credentialId, source, code, httpStatus });
  }).finally(() => {
    asyncDisablingInvalidIds.delete(credentialId);
  });
}
