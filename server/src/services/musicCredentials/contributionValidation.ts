import type { DeviceCredential } from "./kgCredentialDevice";
import { createHash } from "node:crypto";
import { readAppConfig } from "../../db/configStore";
import { nextContributionPatrolAt, type ContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import type { CheckStatus } from "../../db/musicContributionStore";
import { diagnoseCredential, isDiagnosticSource } from "./diagnosticUpstream";
import type { CredentialDiagnosticResult, CredentialDiagnosticStep, VipDetailItem } from "./diagnosticTypes";
import { resolveCredentialFingerprint } from "./fingerprint";
import type { CredentialSource } from "./pool";

export type ContributionCheck = {
  status: Exclude<CheckStatus, "manual">; accountId?: string; isVip?: boolean | null; expiresAt?: number;
  vipDetails?: VipDetailItem[]; reason?: string;
  detail?: Record<string, unknown>;
};

export async function validateContribution(source: CredentialSource, cookie: string, signal?: AbortSignal, credential?: DeviceCredential): Promise<ContributionCheck> {
  const started = Date.now();
  if (!isDiagnosticSource(source)) return { status: "unknown", reason: "此音源需要人工审核", detail: { durationMs: Date.now() - started, diagnosticStatus: "unsupported" } };
  const { bootstrap } = await readAppConfig();
  const steps: CredentialDiagnosticStep[] = [];
  const diagnostic = await diagnoseCredential(source, "membership", cookie, bootstrap, { signal, credential, onStep: step => steps.push(step) });
  return evaluateContributionDiagnostic(diagnostic, Date.now() - started, steps);
}

export function evaluateContributionDiagnostic(diagnostic: Omit<CredentialDiagnosticResult, "mode" | "checkedAt">,
  durationMs: number, steps: CredentialDiagnosticStep[] = []): ContributionCheck {
  const baseDetail: Record<string, unknown> = {
    durationMs,
    upstreamSteps: steps,
    diagnosticStatus: diagnostic.status,
    httpStatus: diagnostic.httpStatus ?? null,
    ...(diagnostic.profile?.detail ?? {}),
  };
  if (diagnostic.status === "expired" || diagnostic.status === "invalid") {
    return { status: "expired", accountId: diagnostic.profile?.accountId, isVip: diagnostic.profile?.isVip ?? null, vipDetails: diagnostic.profile?.vipDetails, reason: diagnostic.message, detail: baseDetail };
  }
  const profile = diagnostic.profile;
  if (!profile || profile.isVip === null) return { status: "unknown", accountId: profile?.accountId, isVip: null, vipDetails: profile?.vipDetails, reason: "暂时无法确认会员状态", detail: baseDetail };
  if (!profile.isVip) return { status: "no_vip", accountId: profile.accountId, isVip: false, vipDetails: profile.vipDetails, reason: "检查到该账号未开通VIP，请更换，如有问题请反馈或联系作者。", detail: baseDetail };
  const expiresAt = profile.vipExpiresAt;
  if (expiresAt && expiresAt <= Date.now()) return { status: "expired", accountId: profile.accountId, isVip: true, expiresAt, vipDetails: profile.vipDetails, reason: "音乐会员已到期", detail: baseDetail };
  return { status: "passed", accountId: profile.accountId, isVip: true, expiresAt, vipDetails: profile.vipDetails, detail: baseDetail };
}

export function contributionFingerprint(source: CredentialSource, cookie: string, verifiedAccountId?: string) {
  if (source === "kg-lite") return resolveCredentialFingerprint(source,cookie) ?? createHash("sha256").update(source + ":raw:" + cookie).digest("hex");
  if (verifiedAccountId && isDiagnosticSource(source)) return createHash("sha256").update(source + ":uid:" + verifiedAccountId).digest("hex");
  return resolveCredentialFingerprint(source, cookie) ?? createHash("sha256").update(source + ":raw:" + cookie).digest("hex");
}

export function checkWindow(policy: ContributionPolicy, check: ContributionCheck, now: number) {
  return { validUntil: check.expiresAt ?? null, nextCheckAt: nextContributionPatrolAt(now, policy.recheckHour) };
}
