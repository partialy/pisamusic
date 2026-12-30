import type { DbTransaction } from "../../db/core/types";
import { forUpdate } from "../../db/musicContributionStore";
import type { ContributionCheck } from "./contributionValidation";
import type { CredentialDiagnosticMode, CredentialDiagnosticResult, VipDetailItem } from "./diagnosticTypes";
import type { CredentialSource } from "./pool";

export type DiagnosticSnapshotTrigger =
  | "admin_diagnostic"
  | "submit"
  | "manual_review"
  | "auto_review"
  | "scheduled"
  | "manual_recheck";

export interface CredentialDiagnosticSnapshot {
  source: CredentialSource;
  trigger: DiagnosticSnapshotTrigger;
  mode: CredentialDiagnosticMode;
  status: string;
  message?: string | null;
  checkedAt: number;
  accountId: string | null;
  isVip: boolean | null;
  vipExpiresAt: number | null;
  vipDetails?: VipDetailItem[];
  recognized?: Record<string, unknown>;
}

function sanitizeRecognizedDetail(raw: Record<string, unknown> | undefined): Record<string, unknown> | undefined {
  if (!raw) return undefined;
  const out: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(raw)) {
    if (key === "upstreamSteps" || key === "upstreamEncrypted" || key === "upstreamStepCount" || key === "durationMs") {
      continue;
    }
    if (value !== undefined) out[key] = value;
  }
  return Object.keys(out).length ? out : undefined;
}

export function buildSnapshotFromDiagnostic(
  source: CredentialSource,
  trigger: DiagnosticSnapshotTrigger,
  result: CredentialDiagnosticResult,
): CredentialDiagnosticSnapshot | null {
  // 检测异常（暂无法确认）时不覆盖既有快照。
  if (result.status === "unavailable") return null;
  // 仅登录态探测成功不含会员字段，不覆盖已识别的会员快照；若确认过期/无效则记录。
  if (result.mode === "login" && result.status === "valid") return null;
  const recognized = sanitizeRecognizedDetail(result.profile?.detail);
  return {
    source,
    trigger,
    mode: result.mode,
    status: result.status,
    message: result.message,
    checkedAt: result.checkedAt,
    accountId: result.profile?.accountId ?? null,
    isVip: result.profile?.isVip ?? null,
    vipExpiresAt: result.profile?.vipExpiresAt ?? null,
    ...(result.profile?.vipDetails?.length ? { vipDetails: result.profile.vipDetails } : {}),
    ...(recognized ? { recognized } : {}),
  };
}

export function buildSnapshotFromContributionCheck(
  source: CredentialSource,
  trigger: DiagnosticSnapshotTrigger,
  check: ContributionCheck,
  checkedAt: number,
): CredentialDiagnosticSnapshot | null {
  // 无法确认状态视为检测异常，不覆盖既有快照。
  if (check.status === "unknown") return null;
  const recognized = sanitizeRecognizedDetail(check.detail);
  const inferredIsVip = check.isVip !== undefined
    ? check.isVip
    : check.status === "passed"
      ? true
      : check.status === "no_vip"
        ? false
        : null;
  return {
    source,
    trigger,
    mode: "membership",
    status: check.status,
    message: check.reason ?? null,
    checkedAt,
    accountId: check.accountId ?? null,
    isVip: inferredIsVip,
    vipExpiresAt: check.expiresAt ?? null,
    ...(check.vipDetails?.length ? { vipDetails: check.vipDetails } : {}),
    ...(recognized ? { recognized } : {}),
  };
}

/**
 * 轮转更新主表检测快照：旧的 diagnostic_data_json 移入 prev_diagnostic_data_json，
 * 新明文 JSON 写入 diagnostic_data_json 并刷新 diagnostic_updated_at。
 * snapshot 为 null（如检测异常）时直接跳过，保留既有数据。
 */
export async function saveDiagnosticSnapshotInTx(
  tx: DbTransaction,
  credentialId: string,
  snapshot: CredentialDiagnosticSnapshot | null,
): Promise<boolean> {
  if (!snapshot) return false;
  const row = await tx.queryOne<{ diagnostic_data_json: string | null }>(
    "SELECT diagnostic_data_json FROM music_source_credentials WHERE id=?" + forUpdate(tx),
    [credentialId],
  );
  if (!row) return false;
  const nextJson = JSON.stringify(snapshot);
  const updatedAt = Number.isSafeInteger(snapshot.checkedAt) && snapshot.checkedAt > 0 ? snapshot.checkedAt : Date.now();
  await tx.execute(
    "UPDATE music_source_credentials SET prev_diagnostic_data_json=?,diagnostic_data_json=?,diagnostic_updated_at=? WHERE id=?",
    [row.diagnostic_data_json ?? null, nextJson, updatedAt, credentialId],
  );
  return true;
}
