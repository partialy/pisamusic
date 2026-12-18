import { createHash, randomUUID } from "node:crypto";
import type { DbClient, DbTransaction } from "../../db/core/types";
import { insertDirectMessageInTx } from "../../db/directMessageStore";
import {
  addContributionValidationLog, activateContribution, candidateCipherContext, forUpdate, insertContributionSubmission,
  readContribution, resolveContributionTarget, type ContributionRow, type SubmissionRow,
} from "../../db/musicContributionStore";
import { lockContributionUser, readContributorIdentity, syncContributorCounts } from "../../db/musicContributorStore";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { pauseBoundRefreshTask, syncBoundRefreshTask } from "./credentialRefreshSchedule";
import { contributionRewardCutoff, readUnsettledContributions, settleContributionInTx, type DailyContribution } from "../../db/musicContributionRewardStore";
import {
  beijingDay, contributionPatrolAt, DAY_MS, dayAt, nextContributionPatrolAt, readContributionPolicy, yesterdayBeijingDay, type ContributionPolicy,
} from "../../db/system/credentialContributionPolicyStore";
import type { TaskHandler, TaskRow } from "../scheduledTasks/types";
import { ensureGrowthTask, syncGrowthTaskSchedule } from "./contributorGrowthJobs";
import { noteAuthorizationValidation } from "../../db/musicCredentialAuthorizationStore";
import { CredentialContributeError } from "./contributeService";
import { checkWindow, contributionFingerprint, validateContribution, type ContributionCheck } from "./contributionValidation";
import { encryptCredential } from "./secret";
import { sendTemplatedNotification } from "../notificationService";

export const CONTRIBUTION_CHECK_TASK = "credential-contribution-check";
export const CONTRIBUTION_REWARD_TASK = "credential-contribution-settle";
const MINUTE = 60_000;
const TASK_NAME = "号池每日巡检与奖励结算";
const REWARD_BATCH_SIZE = 100;

export type ContributionValidator = typeof validateContribution;

type PatrolTaskConfig = {
  mode?: "patrol" | "retry";
  trigger?: "manual";
  schedule?: "daily-jitter";
  lastPatrolDay?: string;
};

function parseTaskConfig(raw: string): PatrolTaskConfig {
  try {
    const parsed = JSON.parse(raw) as Record<string, unknown>;
    return {
      mode: parsed.mode === "retry" ? "retry" : "patrol",
      trigger: parsed.trigger === "manual" ? "manual" : undefined,
      schedule: parsed.schedule === "daily-jitter" ? "daily-jitter" : undefined,
      lastPatrolDay: typeof parsed.lastPatrolDay === "string" ? parsed.lastPatrolDay : undefined,
    };
  } catch {
    return { mode: "patrol" };
  }
}

export function manualContributionTaskConfig(raw: string): PatrolTaskConfig {
  return { ...parseTaskConfig(raw), mode: "patrol", trigger: "manual" };
}

async function findEarliestRetryAt(tx: DbTransaction): Promise<number | null> {
  const row = await tx.queryOne<{ due: number | null }>(
    `SELECT MIN(c.next_check_at) due FROM music_credential_contributions c
     JOIN music_source_credentials m ON m.id=c.credential_id
     WHERE c.review_status='approved' AND c.manual_disabled=0 AND c.withdrawn_at IS NULL
       AND m.enabled=1 AND c.check_failures>=1 AND c.next_check_at IS NOT NULL`,
  );
  return row?.due == null ? null : Number(row.due);
}

export async function ensureContributionTasks(db: DbClient) {
  await ensureGrowthTask(db);
  const now = Date.now();
  const policy = await readContributionPolicy(db);
  const existing = await db.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE id=?", [CONTRIBUTION_CHECK_TASK]);
  if (!existing) {
    const insert = (db.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE") + " INTO scheduled_tasks";
    await db.execute(
      insert + "(id,type,name,config_json,schedule_type,interval_ms,enabled,status,next_run_at,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,1,?,?)",
      [CONTRIBUTION_CHECK_TASK, "CREDENTIAL_VIP_CHECK", TASK_NAME, JSON.stringify({ mode: "patrol", schedule: "daily-jitter" }), "fixed", DAY_MS,
        policy.recheckEnabled ? 1 : 0, policy.recheckEnabled ? "waiting" : "paused",
        policy.recheckEnabled ? nextContributionPatrolAt(now, policy.recheckHour) : null, now, now],
    );
  } else {
    const config = parseTaskConfig(existing.config_json);
    if (config.schedule !== "daily-jitter" && config.trigger !== "manual" && existing.status !== "running") {
      // 保留旧方案尚未执行的巡检日期，避免升级时跳过应结算的一天。
      const oldRunAt = existing.enabled && config.mode === "patrol" && existing.next_run_at != null
        ? Number(existing.next_run_at) : null;
      const nextPatrol = oldRunAt == null ? undefined : Math.max(now, contributionPatrolAt(beijingDay(oldRunAt), policy.recheckHour));
      await writePatrolSchedule(db, existing, config, policy, now, nextPatrol);
    }
  }
  await db.execute(
    "UPDATE scheduled_tasks SET enabled=0,status='paused',next_run_at=NULL,updated_at=? WHERE id=? AND (enabled=1 OR status='waiting')",
    [now, CONTRIBUTION_REWARD_TASK],
  );
}

async function writePatrolSchedule(
  tx: DbTransaction, task: TaskRow, config: PatrolTaskConfig, policy: ContributionPolicy, now: number,
  nextPatrol = nextContributionPatrolAt(now, policy.recheckHour, config.lastPatrolDay), allowRetryWhenDisabled = false,
) {
  const retryAt = policy.recheckEnabled || allowRetryWhenDisabled ? await findEarliestRetryAt(tx) : null;
  const useRetry = retryAt !== null && retryAt < nextPatrol;
  const enabled = policy.recheckEnabled || useRetry;
  const nextRunAt = enabled ? (useRetry ? Math.max(now, retryAt) : nextPatrol) : null;
  await tx.execute(
    "UPDATE scheduled_tasks SET name=?,config_json=?,schedule_type='fixed',interval_ms=?,enabled=?,status=?,next_run_at=?,revision=revision+1,updated_at=? WHERE id=? AND revision=? AND status<>'running' AND lease_owner IS NULL",
    [TASK_NAME, JSON.stringify({ mode: useRetry ? "retry" : "patrol", schedule: "daily-jitter", lastPatrolDay: config.lastPatrolDay }),
      DAY_MS, enabled ? 1 : 0, enabled ? "waiting" : "paused", nextRunAt, now, task.id, task.revision],
  );
}

export async function syncContributionTaskSchedule(tx: DbTransaction, policy: ContributionPolicy, now = Date.now()) {
  await syncGrowthTaskSchedule(tx,policy,now);
  const task = await tx.queryOne<TaskRow>("SELECT * FROM scheduled_tasks WHERE id=?", [CONTRIBUTION_CHECK_TASK]);
  if (task && task.status !== "running") {
    const config = parseTaskConfig(task.config_json);
    if (config.trigger !== "manual") {
      const queuedAt = Number(task.next_run_at);
      const samePatrol = config.mode === "patrol" && task.next_run_at != null &&
        queuedAt === contributionPatrolAt(beijingDay(queuedAt), policy.recheckHour);
      await writePatrolSchedule(tx, task, config, policy, now, samePatrol ? queuedAt : undefined);
    }
  }
  await tx.execute(
    "UPDATE scheduled_tasks SET enabled=0,status='paused',next_run_at=NULL,updated_at=? WHERE id=? AND (enabled=1 OR status='waiting')",
    [now, CONTRIBUTION_REWARD_TASK],
  );
}

type Credentials = NonNullable<Awaited<ReturnType<MusicCredentialStore["readSecret"]>>>;

async function sendDisableNotice(tx: DbTransaction, credentialId: string, source: string, revision: number, userId: string, now: number, afterRetryUnknown: boolean) {
  const noticeId = createHash("sha256").update(`contrib-disable:${credentialId}:${beijingDay(now)}:${revision}`).digest("hex").slice(0, 32);
  const sent = await tx.queryOne("SELECT id FROM direct_messages WHERE id=?", [noticeId]);
  if (sent) return;
  const stillContributor = await readContributorIdentity(tx, userId, now);
  const content = afterRetryUnknown
    ? (stillContributor
      ? "您的投稿复试校验仍无法确认，该账号已自动禁用，请前往三方账号检查或更新（您仍有其他有效投稿账号，投稿人身份保持有效）。"
      : "您的投稿复试校验仍无法确认，该账号已自动禁用，投稿人身份已暂停，请前往三方账号检查或更新。")
    : (stillContributor
      ? "您的投稿已失效或未开通会员，该账号已自动禁用，请尽快前往三方账号更新（您仍有其他有效投稿账号，投稿人身份保持有效）。"
      : "您的投稿已失效或未开通会员，该账号已自动禁用，您的投稿人身份已失效，请尽快前往三方账号更新。");
  await insertDirectMessageInTx(tx, { id: noticeId, target: { kind: "user", id: userId }, content, createdByAdmin: "SYSTEM", createdAt: now });
  await sendTemplatedNotification({
    userId,
    templateCode: "firefly_credential_disabled",
    dedupeKey: `firefly-disable:${credentialId}:${beijingDay(now)}:${revision}`,
    variables: {
      source: source.toUpperCase(),
      reason: content,
    },
    db: tx,
  }).catch(() => undefined);
}

type PatrolOutcome = "passed" | "pending_retry" | "disabled" | "skipped";
type SettlementTotals = {
  rewarded: number;
  granted: number;
  rewardFailures: number;
};
type PatrolApplyResult = SettlementTotals & { outcome: PatrolOutcome };

async function settlePendingRewards(db: DbClient, policy: ContributionPolicy, now: number, cutoff: string, signal: AbortSignal) {
  const totals: SettlementTotals = { rewarded: 0, granted: 0, rewardFailures: 0 };
  if (!policy.rewardsEnabled) return totals;
  const yesterday = yesterdayBeijingDay(now);
  let cursor: Pick<DailyContribution, "day_key" | "credential_id"> | undefined;
  while (!signal.aborted) {
    const batch = await readUnsettledContributions(db, cutoff, now, REWARD_BATCH_SIZE, cursor);
    for (const key of batch) {
      if (signal.aborted) break;
      try {
        const reward = await db.transaction(tx => settleContributionInTx(tx, key, now, {
          skipCutoffCheck: true, scheduled: true, policyOverride: key.day_key === yesterday ? policy : undefined,
        }));
        if (!reward) continue;
        totals.rewarded++;
        if (reward.status === "granted") totals.granted += reward.amount;
        if (reward.status === "failed") totals.rewardFailures++;
      } catch {
        totals.rewardFailures++;
        console.warn("[credential-reward] 定时结算未完成", { credentialId: key.credential_id, day: key.day_key });
      }
    }
    if (batch.length < REWARD_BATCH_SIZE) break;
    cursor = batch[batch.length - 1];
  }
  return totals;
}

async function applyPatrolResult(
  tx: DbTransaction,
  credential: Credentials["row"],
  cookie: string,
  check: ContributionCheck,
  policy: ContributionPolicy,
  now: number,
  options: { isManual: boolean; isRetryOnly: boolean; lastPatrolDay?: string; rewardDay: string },
): Promise<PatrolApplyResult> {
  const userId = credential.submitted_by_user_id;
  if (!userId || !await lockContributionUser(tx, userId)) {
    return { outcome: "skipped", rewarded: 0, granted: 0, rewardFailures: 0 };
  }
  const current = await tx.queryOne<{ revision: number; enabled: number }>(
    "SELECT revision,enabled FROM music_source_credentials WHERE id=?" + forUpdate(tx), [credential.id],
  );
  if (!current || Number(current.revision) !== Number(credential.revision) || !current.enabled) {
    return { outcome: "skipped", rewarded: 0, granted: 0, rewardFailures: 0 };
  }
  const state = await readContribution(tx, credential.id);
  if (!state || state.withdrawn_at != null || state.manual_disabled || state.review_status !== "approved") {
    return { outcome: "skipped", rewarded: 0, granted: 0, rewardFailures: 0 };
  }

  const trigger = options.isManual ? "manual_recheck" : "scheduled";
  const attempt = options.isRetryOnly ? 2 : 1;

  if (check.status === "passed") {
    const nextDaily = nextContributionPatrolAt(now, policy.recheckHour, options.lastPatrolDay);
    await tx.execute(
      "UPDATE music_source_credentials SET enabled=1,status='healthy',cooldown_until=NULL,last_error=NULL,revision=revision+1,updated_at=? WHERE id=?",
      [now, credential.id],
    );
    await tx.execute(
      "UPDATE music_credential_contributions SET check_status='passed',valid_until=?,next_check_at=?,checked_at=?,check_failures=0,updated_at=? WHERE credential_id=?",
      [check.expiresAt ?? null, nextDaily, now, now, credential.id],
    );
    await addContributionValidationLog(tx, {
      credentialId: credential.id, userId, source: credential.source, trigger, result: "passed",
      reason: options.isRetryOnly ? "10 分钟复试校验通过" : "每日巡检校验通过",
      detail: { ...(check.detail ?? {}), attempt, retried: options.isRetryOnly, disabled: false, finalAction: "kept_enabled" },
      now,
    });
    await syncBoundRefreshTask(tx, credential, cookie, { create: state.check_status === "manual" });
    await syncContributorCounts(tx, userId, now, true);
    let rewarded = 0, granted = 0, rewardFailures = 0;
    if (policy.rewardsEnabled) {
      const reward = await settleContributionInTx(
        tx,
        { credential_id: credential.id, day_key: options.rewardDay, user_id: userId, source: credential.source },
        now,
        { skipCutoffCheck: true, scheduled: true, policyOverride: policy },
      );
      if (reward) {
        rewarded = 1;
        if (reward.status === "granted") granted = reward.amount;
        if (reward.status === "failed") rewardFailures = 1;
      }
    }
    return { outcome: "passed", rewarded, granted, rewardFailures };
  }

  if (check.status === "unknown" && !options.isRetryOnly) {
    const retryAt = now + policy.retryMinutes * MINUTE;
    const reason = `首次校验无法确认，将于 ${policy.retryMinutes} 分钟后复试${check.reason ? `：${check.reason}` : ""}`;
    await tx.execute(
      "UPDATE music_credential_contributions SET check_status='unknown',next_check_at=?,checked_at=?,check_failures=1,updated_at=? WHERE credential_id=?",
      [retryAt, now, now, credential.id],
    );
    await addContributionValidationLog(tx, {
      credentialId: credential.id, userId, source: credential.source, trigger, result: "unknown", reason,
      detail: {
        ...(check.detail ?? {}), attempt: 1, retried: false, disabled: false,
        retryAt, finalAction: "scheduled_retry", originalReason: check.reason ?? null,
      },
      now,
    });
    return { outcome: "pending_retry", rewarded: 0, granted: 0, rewardFailures: 0 };
  }

  const afterRetryUnknown = options.isRetryOnly && check.status === "unknown";
  const reason = options.isRetryOnly
    ? (afterRetryUnknown
      ? `${policy.retryMinutes} 分钟后复试仍无法确认，已自动禁用${check.reason ? `：${check.reason}` : ""}`
      : `${policy.retryMinutes} 分钟后复试确认失效，已自动禁用${check.reason ? `：${check.reason}` : ""}`)
    : `${check.reason || "账号已失效"}（已自动禁用）`;

  await tx.execute(
    "UPDATE music_source_credentials SET enabled=0,status=CASE WHEN ?='expired' THEN 'invalid' ELSE status END,revision=revision+1,updated_at=? WHERE id=?",
    [check.status, now, credential.id],
  );
  await tx.execute(
    "UPDATE music_credential_contributions SET check_status=?,valid_until=NULL,next_check_at=NULL,checked_at=?,check_failures=?,updated_at=? WHERE credential_id=?",
    [check.status, now, options.isRetryOnly ? 2 : 0, now, credential.id],
  );
  await addContributionValidationLog(tx, {
    credentialId: credential.id, userId, source: credential.source, trigger, result: check.status, reason,
    detail: {
      ...(check.detail ?? {}), attempt, retried: options.isRetryOnly, disabled: true,
      finalAction: options.isRetryOnly ? "disabled_after_retry" : "disabled_immediately",
      originalReason: check.reason ?? null,
    },
    now,
  });
  await pauseBoundRefreshTask(tx, credential.id);
  await syncContributorCounts(tx, userId, now, false);
  await sendDisableNotice(tx, credential.id, credential.source, Number(current.revision) + 1, userId, now, afterRetryUnknown);
  return { outcome: "disabled", rewarded: 0, granted: 0, rewardFailures: 0 };
}

async function checkForCredential(credential: Credentials, validator: ContributionValidator, signal?: AbortSignal): Promise<ContributionCheck> {
  const check = await validator(credential.row.source, credential.cookie, signal, credential);
  if (check.accountId && credential.row.account_fingerprint &&
      contributionFingerprint(credential.row.source, credential.cookie, check.accountId) !== credential.row.account_fingerprint) {
    return { status: "expired", reason: "当前凭据与已审核账号不一致", detail: check.detail };
  }
  return check;
}

export function contributionCheckHandler(db: DbClient, validator: ContributionValidator = validateContribution): TaskHandler {
  return async (task, signal) => {
    const now = Date.now();
    const policy = await readContributionPolicy(db);
    const config = parseTaskConfig(task.config_json);
    const isManual = config.trigger === "manual";
    const isRetryOnly = !isManual && config.mode === "retry";
    const isPatrol = !isManual && !isRetryOnly;

    if (isPatrol && !policy.recheckEnabled) {
      return {
        success: true,
        detail: { mode: "patrol", skipped: "disabled" },
        pause: true,
      };
    }

    // 已入账奖励按账本发放，账号失效或无可用凭据仍可结算。
    const lastPatrolDay = isPatrol ? beijingDay(now) : config.lastPatrolDay;
    const cutoff = isPatrol ? beijingDay(now) : contributionRewardCutoff(now, policy.recheckHour);
    const rewardDay = yesterdayBeijingDay(now);
    const rewards = await settlePendingRewards(db, policy, now, cutoff, signal);
    const targets = isRetryOnly
      ? await db.query<ContributionRow>(
        `SELECT c.* FROM music_credential_contributions c
         JOIN music_source_credentials m ON m.id=c.credential_id
         WHERE c.review_status='approved' AND c.manual_disabled=0 AND c.withdrawn_at IS NULL
           AND m.enabled=1 AND c.check_failures>=1 AND c.next_check_at<=?
         ORDER BY c.next_check_at,c.credential_id`,
        [now],
      )
      : await db.query<ContributionRow>(
        `SELECT c.* FROM music_credential_contributions c
         JOIN music_source_credentials m ON m.id=c.credential_id
         WHERE c.review_status='approved' AND c.manual_disabled=0 AND c.withdrawn_at IS NULL
           AND m.enabled=1
         ORDER BY c.credential_id`,
      );

    const store = new MusicCredentialStore(db);
    const detail = {
      mode: isRetryOnly ? "retry" : isManual ? "manual" : "patrol",
      checked: 0, passed: 0, pendingRetry: 0, disabled: 0,
      ...rewards, skippedUnsupported: 0,
    };

    for (const state of targets) {
      if (signal.aborted) break;
      if (!policy.autoSources.includes(state.source)) {
        detail.skippedUnsupported++;
        continue;
      }
      const credential = await store.readSecret(state.credential_id).catch(() => null);
      let row = credential?.row ?? null;
      let check: ContributionCheck;
      if (!credential) {
        row = await store.read(state.credential_id);
        if (!row) continue;
        check = { status: "unknown", reason: "凭据暂时无法读取" };
      } else {
        check = await checkForCredential(credential, validator, signal);
      }
      detail.checked++;
      const applied = await db.transaction(async tx=>{
        const result=await applyPatrolResult(tx,row!,credential?.cookie??"",check,policy,Date.now(),{isManual,isRetryOnly,lastPatrolDay,rewardDay});
        if(result.outcome!=="skipped"){
          if(check.status==="passed")await noteAuthorizationValidation(tx,row!.id,"passed",Date.now());
          else if(check.detail?.diagnosticStatus==="expired"||check.detail?.diagnosticStatus==="invalid")await noteAuthorizationValidation(tx,row!.id,"invalid",Date.now(),String(check.detail.diagnosticStatus));
        }
        return result;
      });
      if (applied.outcome === "passed") {
        detail.passed++;
        detail.rewarded += applied.rewarded;
        detail.granted += applied.granted;
        detail.rewardFailures += applied.rewardFailures;
      } else if (applied.outcome === "pending_retry") {
        detail.pendingRetry++;
      } else if (applied.outcome === "disabled") {
        detail.disabled++;
      }
    }

    const finishNow = Date.now();
    return {
      success: detail.rewardFailures === 0,
      detail: { ...detail, ...(detail.rewardFailures ? { reason: "部分奖励发放失败，请查看发放记录" } : {}) },
      commit: async tx => {
        await tx.execute("DELETE FROM music_credential_validation_logs WHERE created_at<?", [finishNow - 90 * DAY_MS]);
        // Usage event cleanup belongs to the independent growth task.
        const currentPolicy = await readContributionPolicy(tx);
        await writePatrolSchedule(tx, task, { lastPatrolDay }, currentPolicy, finishNow, undefined, !policy.recheckEnabled && !isPatrol);
      },
    };
  };
}

export function contributionRewardHandler(_db: DbClient): TaskHandler {
  return async () => ({
    success: true,
    detail: { deprecated: true },
    nextDelayMs: DAY_MS,
    commit: async tx => {
      await tx.execute(
        "UPDATE scheduled_tasks SET enabled=0,status='paused',next_run_at=NULL,updated_at=? WHERE id=?",
        [Date.now(), CONTRIBUTION_REWARD_TASK],
      );
    },
  });
}

async function applyManualRecheck(
  tx: DbTransaction,
  credential: Credentials["row"],
  cookie: string,
  check: ContributionCheck,
  policy: ContributionPolicy,
  now: number,
  actor: string,
  resume: boolean,
) {
  const userId = credential.submitted_by_user_id;
  if (!userId || !await lockContributionUser(tx, userId)) return false;
  const current = await tx.queryOne<{ revision: number; enabled: number }>(
    "SELECT revision,enabled FROM music_source_credentials WHERE id=?" + forUpdate(tx), [credential.id],
  );
  if (!current || Number(current.revision) !== Number(credential.revision)) return false;
  const state = await readContribution(tx, credential.id);
  if (!state || state.withdrawn_at != null || (state.manual_disabled && !resume)) return false;

  if (check.status === "passed") {
    await tx.execute(
      "UPDATE music_source_credentials SET enabled=1,status='healthy',cooldown_until=NULL,last_error=NULL,revision=revision+1,updated_at=? WHERE id=?",
      [now, credential.id],
    );
    await tx.execute(
      "UPDATE music_credential_contributions SET check_status='passed',valid_until=?,next_check_at=?,checked_at=?,check_failures=0,manual_disabled=?,updated_at=? WHERE credential_id=?",
      [check.expiresAt ?? null, nextContributionPatrolAt(now, policy.recheckHour), now, resume ? 0 : state.manual_disabled, now, credential.id],
    );
    await addContributionValidationLog(tx, {
      credentialId: credential.id, userId, source: credential.source, trigger: "manual_recheck",
      result: "passed", reason: check.reason, actor, detail: check.detail ?? null, now,
    });
    await noteAuthorizationValidation(tx, credential.id, "passed", now);
    await syncBoundRefreshTask(tx, { ...credential, enabled: 1 }, cookie, { create: true });
    await syncContributorCounts(tx, userId, now, true);
    return true;
  }

  if (check.status === "unknown") {
    await tx.execute(
      "UPDATE music_credential_contributions SET check_status='unknown',checked_at=?,updated_at=? WHERE credential_id=?",
      [now, now, credential.id],
    );
    await addContributionValidationLog(tx, {
      credentialId: credential.id, userId, source: credential.source, trigger: "manual_recheck",
      result: "unknown", reason: check.reason ?? "人工复检暂无法确认会员状态", actor, detail: check.detail ?? null, now,
    });
    return true;
  }

  await tx.execute(
    "UPDATE music_source_credentials SET enabled=0,status=CASE WHEN ?='expired' THEN 'invalid' ELSE status END,revision=revision+1,updated_at=? WHERE id=?",
    [check.status, now, credential.id],
  );
  await tx.execute(
    "UPDATE music_credential_contributions SET check_status=?,valid_until=NULL,next_check_at=NULL,checked_at=?,updated_at=? WHERE credential_id=?",
    [check.status, now, now, credential.id],
  );
  await addContributionValidationLog(tx, {
    credentialId: credential.id, userId, source: credential.source, trigger: "manual_recheck",
    result: check.status, reason: check.reason, actor, detail: check.detail ?? null, now,
  });
  if (check.detail?.diagnosticStatus === "expired" || check.detail?.diagnosticStatus === "invalid") {
    await noteAuthorizationValidation(tx, credential.id, "invalid", now, String(check.detail.diagnosticStatus));
  }
  await pauseBoundRefreshTask(tx, credential.id);
  await syncContributorCounts(tx, userId, now, false);
  await sendDisableNotice(tx, credential.id, credential.source, Number(current.revision) + 1, userId, now, false);
  return true;
}

export async function manuallyRecheckContribution(db: DbClient, id: string, actor: string, resume: boolean) {
  const credential = await new MusicCredentialStore(db).readSecret(id);
  const userId = credential?.row.submitted_by_user_id;
  if (!credential || !userId) throw new CredentialContributeError("投稿账号不存在", 404);
  const policy = await readContributionPolicy(db);
  const result = await validateContribution(credential.row.source, credential.cookie, undefined, credential);
  const state = await readContribution(db, id);
  if (state) {
    const check = result.accountId && contributionFingerprint(credential.row.source, credential.cookie, result.accountId) !== credential.row.account_fingerprint
      ? { status: "expired", reason: "当前凭据与已审核账号不一致", detail: result.detail } as const : result;
    if (!await db.transaction(tx => applyManualRecheck(tx, credential.row, credential.cookie, check, policy, Date.now(), actor, resume))) {
      throw new CredentialContributeError("账号已撤回、手动停用或版本已变化", 409);
    }
    const {upstreamSteps, ...detail} = check.detail ?? {};
    return {...check, detail};
  }
  // 历史凭据保留现有启停状态，管理员可转入审核流程。
  return db.transaction(async tx => {
    if (!await lockContributionUser(tx, userId)) throw new CredentialContributeError("投稿用户已注销", 404);
    const row = await tx.queryOne<{ revision: number }>("SELECT revision FROM music_source_credentials WHERE id=?" + forUpdate(tx), [id]);
    if (!row || Number(row.revision) !== Number(credential.row.revision) || await readContribution(tx, id)) {
      throw new CredentialContributeError("账号刚刚更新，请重试", 409);
    }
    const now = Date.now();
    const fingerprint = contributionFingerprint(credential.row.source, credential.cookie, result.accountId);
    const matches = await resolveContributionTarget(tx, credential.row.source, [fingerprint], id);
    if (matches.some(match => match.id !== id)) throw new CredentialContributeError("该三方账号存在历史重复记录，请先处理", 409);
    const submission: SubmissionRow = {
      id: randomUUID(), user_id: userId, credential_id: id, source: credential.row.source,
      idempotency_key: randomUUID(), fingerprint, base_revision: Number(row.revision), decision: "pending",
      reason: result.reason ?? null, candidate_encrypted: null, created_at: now, updated_at: now,
    };
    if (result.status === "passed" && resume) {
      if (!await activateContribution(tx, submission, {
        cookie: credential.cookie, fingerprint, name: credential.row.name, mode: "manual", check: "passed", ...checkWindow(policy, result, now), now,
      }, id)) throw new CredentialContributeError("账号刚刚更新，请重试", 409);
      submission.decision = "approved";
    } else if (result.status === "unknown" || result.status === "passed") {
      submission.candidate_encrypted = encryptCredential(credential.cookie, candidateCipherContext(submission.id));
    } else {
      submission.decision = result.status;
    }
    await tx.execute("DELETE FROM music_credential_authorizations WHERE id IN (SELECT id FROM music_credential_submissions WHERE credential_id=? AND decision='pending')",[id]);
    await tx.execute("DELETE FROM music_credential_devices WHERE id IN (SELECT id FROM music_credential_submissions WHERE credential_id=? AND decision='pending')",[id]);
    await tx.execute("UPDATE music_credential_submissions SET decision='rejected',reason=?,candidate_encrypted=NULL,updated_at=? WHERE credential_id=? AND decision='pending'", ["有更新的复检申请", now, id]);
    await insertContributionSubmission(tx, submission);
    await addContributionValidationLog(tx, { credentialId: id, userId, source: credential.row.source,
      trigger: "manual_recheck", result: result.status, reason: result.reason, detail: result.detail ?? null, now, actor });
    const {upstreamSteps, ...detail} = result.detail ?? {};
    return { ...result, detail, accountId: undefined, submissionId: submission.id };
  });
}
