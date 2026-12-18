import { createHash } from "node:crypto";
import { recordGrowthUsage } from "./musicContributorGrowthStore";
import type { DbClient, DbTransaction } from "./core/types";
import { forUpdate } from "./musicContributionStore";
import { ACTIVE_CONTRIBUTION, lockContributionUser } from "./musicContributorStore";
import { adjustExtraQuotaInTx } from "./songDownloadStore";
import { beijingDay, contributionDefaults, contributionPatrolAt, DAY_MS, dayAt, readContributionPolicy, yesterdayBeijingDay, type ContributionPolicy } from "./system/credentialContributionPolicyStore";
import { sendTemplatedNotification } from "../services/notificationService";

export type ContributionUsage = { credentialId: string; revision: number; occurredAt: number };
export type DailyContribution = { credential_id: string; day_key: string; user_id: string; source: string; rewardable_count: number };
type ContributionRewardKey = Pick<DailyContribution, "credential_id" | "day_key" | "user_id" | "source">;
const REWARD_RETRY_DELAY_MS = 15 * 60_000;
export type SettleContributionOptions = {
  skipCutoffCheck?: boolean;
  previewToday?: boolean;
  scheduled?: boolean;
  policyOverride?: Pick<ContributionPolicy, "ratioBps" | "dailyMin" | "dailyCap">;
};

export function contributionRewardCutoff(now: number, recheckHour: number) {
  const today = beijingDay(now);
  return now < contributionPatrolAt(today, recheckHour) ? yesterdayBeijingDay(now) : today;
}

export async function recordContributionUsage(db: DbClient, eventId: string, usage: ContributionUsage) {
  const now=Date.now();
  if (!Number.isSafeInteger(usage.occurredAt) || usage.occurredAt<dayAt(beijingDay(now-7*DAY_MS),0) || usage.occurredAt>now+60_000) return;
  const day = beijingDay(usage.occurredAt);
  await db.transaction(async tx => {
    const row = await tx.queryOne<{ user_id: string; source: string }>(
      `SELECT c.user_id,c.source FROM music_credential_contributions c JOIN music_source_credentials m ON m.id=c.credential_id
       WHERE c.credential_id=? AND m.revision=? AND ${ACTIVE_CONTRIBUTION}` + forUpdate(tx), [usage.credentialId, usage.revision],
    );
    if (!row) return;
    const insert = (tx.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE") + " INTO music_credential_usage_events (id,credential_id,user_id,occurred_at) VALUES(?,?,?,?)";
    const created = await tx.execute(insert, [eventId, usage.credentialId, row.user_id, usage.occurredAt]);
    if (!created.affectedRows) return;
    await recordGrowthUsage(tx,usage.credentialId,row.user_id,row.source,usage.occurredAt);
    if (!(await readContributionPolicy(tx)).rewardsEnabled) return;
    // Use the same daily-row then reward-log lock order as reward settlement.
    await tx.queryOne("SELECT credential_id FROM music_credential_daily_stats WHERE credential_id=? AND day_key=?" + forUpdate(tx),[usage.credentialId,day]);
    // Already-settled reward days remain immutable; late valid usage still counts toward growth.
    if (await tx.queryOne("SELECT credential_id FROM music_credential_reward_logs WHERE credential_id=? AND day_key=?" + forUpdate(tx), [usage.credentialId, day])) return;
    const query = tx.dialect === "mysql"
      ? "INSERT INTO music_credential_daily_stats (credential_id,day_key,user_id,source,rewardable_count,updated_at) VALUES(?,?,?,?,1,?) ON DUPLICATE KEY UPDATE rewardable_count=rewardable_count+1,updated_at=VALUES(updated_at)"
      : "INSERT INTO music_credential_daily_stats (credential_id,day_key,user_id,source,rewardable_count,updated_at) VALUES(?,?,?,?,1,?) ON CONFLICT(credential_id,day_key) DO UPDATE SET rewardable_count=rewardable_count+1,updated_at=excluded.updated_at";
    await tx.execute(query, [usage.credentialId, day, row.user_id, row.source, usage.occurredAt]);

  });
}

export function readUnsettledContributions(
  tx: DbTransaction, before: string, now: number, limit: number,
  after?: Pick<ContributionRewardKey, "day_key" | "credential_id">,
) {
  const retryBefore = now - REWARD_RETRY_DELAY_MS;
  const cursor = (alias: "d" | "r") => after
    ? `AND (${alias}.day_key>? OR (${alias}.day_key=? AND ${alias}.credential_id>?))` : "";
  const cursorParams = after ? [after.day_key, after.day_key, after.credential_id] : [];
  return tx.query<ContributionRewardKey>(
    `SELECT * FROM (
       SELECT d.credential_id,d.day_key,d.user_id,d.source FROM music_credential_daily_stats d
       LEFT JOIN music_credential_reward_logs r ON r.credential_id=d.credential_id AND r.day_key=d.day_key
       WHERE d.day_key<? AND ((r.credential_id IS NULL AND d.rewardable_count>0) OR (r.status='failed' AND r.updated_at<=?))
       ${cursor("d")}
       UNION ALL
       SELECT r.credential_id,r.day_key,r.user_id,r.source FROM music_credential_reward_logs r
       LEFT JOIN music_credential_daily_stats d ON d.credential_id=r.credential_id AND d.day_key=r.day_key
       WHERE r.day_key<? AND r.status='failed' AND r.updated_at<=? AND d.credential_id IS NULL
       ${cursor("r")}
     ) AS pending_rewards ORDER BY day_key,credential_id LIMIT ?`,
    [before, retryBefore, ...cursorParams, before, retryBefore, ...cursorParams, limit],
  );
}

export function calculateContributionReward(count: number, ratioBps: number, cap: number | null, min: number | null = null) {
  if (!Number.isSafeInteger(count) || count < 0) throw new Error("贡献次数超出有效范围");
  const base = Number(BigInt(count) * BigInt(ratioBps) / 10_000n);
  const amount = min !== null && min > 0 ? Math.max(base, min) : base;
  return cap === null ? amount : Math.min(cap, amount);
}

export async function settleContributionInTx(
  tx: DbTransaction,
  key: Pick<DailyContribution, "credential_id" | "day_key" | "user_id"> & { source?: string },
  now: number,
  options?: SettleContributionOptions,
) {
  const policy = await readContributionPolicy(tx);
  if (options?.scheduled && !policy.rewardsEnabled) return null;
  const today = beijingDay(now);
  if (options?.skipCutoffCheck) {
    if (key.day_key > today || (key.day_key === today && !options.previewToday)) throw new Error("该日期尚未进入结算窗口");
  } else {
    const cutoff = contributionRewardCutoff(now, policy.recheckHour);
    if (key.day_key >= cutoff) throw new Error("该日期尚未进入结算窗口");
  }
  const user = await lockContributionUser(tx, key.user_id);
  const params = [key.credential_id, key.day_key];
  const row = await tx.queryOne<DailyContribution>("SELECT * FROM music_credential_daily_stats WHERE credential_id=? AND day_key=?" + forUpdate(tx), params);
  if (row && row.user_id !== key.user_id) return null;
  if (!row && !key.source) return null;
  const source = row?.source ?? key.source!;
  const existing = await tx.queryOne<{ status: string; ratio_bps: number; amount: number; eligible_count: number; user_id: string; updated_at: number }>(
    "SELECT status,ratio_bps,amount,eligible_count,user_id,updated_at FROM music_credential_reward_logs WHERE credential_id=? AND day_key=?" + forUpdate(tx), params,
  );
  if (existing && existing.user_id !== key.user_id) return null;
  if (existing && existing.status !== "failed") {
    return options?.scheduled ? null : { status: existing.status, amount: Number(existing.amount) };
  }
  if (existing && options?.scheduled && Number(existing.updated_at) > now - REWARD_RETRY_DELAY_MS) return null;
  const activePolicy = options?.policyOverride ?? policy;
  const ratio = existing ?? (options?.policyOverride
    ? null
    : await tx.queryOne<{ ratio_bps: number; daily_cap: number | null }>(
      "SELECT ratio_bps,daily_cap FROM music_credential_reward_policies WHERE day_key<=? ORDER BY day_key DESC LIMIT 1", [key.day_key],
    ));
  const ratioBps = Number(ratio?.ratio_bps ?? activePolicy.ratioBps ?? contributionDefaults.ratioBps);
  const count = Number(existing?.eligible_count ?? row?.rewardable_count ?? 0);
  const cap = ratio && "daily_cap" in ratio
    ? (ratio.daily_cap != null ? Number(ratio.daily_cap) : null)
    : activePolicy.dailyCap;
  const min = activePolicy.dailyMin ?? null;
  const amount = existing ? Number(existing.amount) : calculateContributionReward(count, ratioBps, cap, min);
  let status = !user ? "skipped" : amount ? "granted" : "zero";
  let error: string | null = !user ? "USER_MISSING" : null;
  if (status === "granted") {
    await tx.execute("SAVEPOINT credential_reward");
    try {
      const tally = await tx.execute("UPDATE music_contributors SET total_downloads_earned=total_downloads_earned+?,updated_at=? WHERE user_id=?", [amount, now, key.user_id]);
      if (!tally.affectedRows) throw new Error("投稿人账本缺失");
      await adjustExtraQuotaInTx(tx, {
        subjectType: "user", subjectKey: key.user_id, delta: amount, sourceType: "credential_contribution",
        refId: createHash("sha256").update(key.credential_id + ":" + key.day_key).digest("hex"),
        remark: key.day_key + " 投稿贡献奖励", nowMs: now,
      });
    } catch (failure) {
      const code = failure && typeof failure === "object" && "code" in failure ? String(failure.code) : "";
      const safeCode = /^(?:DB_[A-Z_]+|ER_[A-Z_]+|SQLITE_[A-Z_]+|ERR_SQLITE_ERROR)$/.test(code) ? code : "QUOTA_ADJUST_FAILED";
      console.warn("[credential-reward] 发放失败", { credentialId: key.credential_id, day: key.day_key, code: safeCode });
      await tx.execute("ROLLBACK TO SAVEPOINT credential_reward");
      status = "failed";
      error = safeCode;
    }
    await tx.execute("RELEASE SAVEPOINT credential_reward");
  }
  if (existing) {
    await tx.execute("UPDATE music_credential_reward_logs SET status=?,error_code=?,updated_at=? WHERE credential_id=? AND day_key=?", [status, error, now, ...params]);
  } else {
    await tx.execute("INSERT INTO music_credential_reward_logs (credential_id,day_key,user_id,source,eligible_count,ratio_bps,amount,status,error_code,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
      [key.credential_id, key.day_key, key.user_id, source, count, ratioBps, amount, status, error, now, now]);
  }
  if (status === "granted" && amount > 0 && !options?.previewToday) {
    await sendTemplatedNotification({
      userId: key.user_id,
      templateCode: "firefly_reward_settled",
      dedupeKey: `firefly-reward:${key.credential_id}:${key.day_key}`,
      variables: {
        rewardText: `+${amount} 次永久下载`,
        periodLabel: key.day_key,
        source: source.toUpperCase(),
      },
      db: tx,
    }).catch(() => undefined);
  }
  return { status, amount };
}
