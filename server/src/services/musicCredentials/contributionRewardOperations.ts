import { createHash } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import type { DbClient, DbTransaction } from "../../db/core/types";
import { settleContributionInTx, type DailyContribution } from "../../db/musicContributionRewardStore";
import { ACTIVE_CONTRIBUTION } from "../../db/musicContributorStore";
import { beijingDay, yesterdayBeijingDay, dayAt, DAY_MS, readContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import { bodyRecord, CredentialContributeError } from "./contributeService";

type Key = Pick<DailyContribution, "credential_id" | "day_key" | "user_id" | "source">;
type RewardRow = Key & { eligible_count: number; ratio_bps: number; amount: number; status: string; error_code: string | null; created_at: number; updated_at: number };
const MAX_BATCH = 100;
class PreviewRollback extends Error {
  constructor(readonly result: RewardBatch) { super("REWARD_PREVIEW_ROLLBACK"); }
}
type RewardBatch = { list: (RewardRow & { alreadySettled: boolean })[]; hasMore: boolean; token: string; date: string | null; totalAmount: number; rewardsEnabled: boolean };

async function candidates(tx: DbTransaction, day: string | null, today: string) {
  const sql = day
    ? `SELECT credential_id,day_key,user_id,source FROM music_credential_daily_stats WHERE day_key=?
       UNION SELECT credential_id,day_key,user_id,source FROM music_credential_reward_logs WHERE day_key=?
       UNION SELECT c.credential_id,?,c.user_id,c.source FROM music_credential_contributions c
       JOIN music_source_credentials m ON m.id=c.credential_id WHERE ${ACTIVE_CONTRIBUTION} AND m.created_at<?`
    : `SELECT d.credential_id,d.day_key,d.user_id,d.source FROM music_credential_daily_stats d
       LEFT JOIN music_credential_reward_logs r ON r.credential_id=d.credential_id AND r.day_key=d.day_key
       WHERE d.day_key<? AND (r.status IS NULL OR r.status='failed')
       UNION SELECT credential_id,day_key,user_id,source FROM music_credential_reward_logs WHERE day_key<? AND status='failed'`;
  return tx.query<Key>(`SELECT * FROM (${sql}) AS candidates ORDER BY day_key,credential_id LIMIT ?`,
    day ? [day, day, day, dayAt(day,0)+DAY_MS, MAX_BATCH+1] : [today,today,MAX_BATCH+1]);
}

export async function runRewardBatch(db: DbClient, input: unknown, execute = false, now = Date.now()): Promise<RewardBatch> {
  const body = bodyRecord(input);
  const mode = body.mode;
  if (mode !== "today" && mode !== "yesterday" && mode !== "history") throw new CredentialContributeError("结算范围无效");
  if (execute && (mode !== "history" || typeof body.token !== "string")) throw new CredentialContributeError("请先预览历史奖励并确认");
  const today = beijingDay(now);
  const day = mode === "history" ? null : mode === "today" ? today : yesterdayBeijingDay(now);
  try {
    return await db.transaction(async tx => {
      const policy = await readContributionPolicy(tx);
      if (execute && !policy.rewardsEnabled) throw new CredentialContributeError("贡献奖励已关闭，请先启用");
      const rows = await candidates(tx, day, today);
      const list: RewardBatch["list"] = [];
      for (const key of rows.slice(0, MAX_BATCH)) {
        const params = [key.credential_id, key.day_key];
        const existing = await tx.queryOne<RewardRow>("SELECT * FROM music_credential_reward_logs WHERE credential_id=? AND day_key=?", params);
        if (existing && existing.user_id !== key.user_id) throw new CredentialContributeError("历史奖励归属不一致，请人工核对", 409);
        const alreadySettled = !!existing && existing.status !== "failed";
        await settleContributionInTx(tx, key, now, { skipCutoffCheck: true, previewToday: !execute && mode === "today", ...(day ? { policyOverride: policy } : {}) });
        const row = await tx.queryOne<RewardRow>("SELECT * FROM music_credential_reward_logs WHERE credential_id=? AND day_key=?", params);
        if (row) list.push({ ...row, alreadySettled });
      }
      const totalAmount = list.reduce((sum, r) => sum + (!r.alreadySettled && r.status === "granted" ? Number(r.amount) : 0), 0);
      const token = createHash("sha256").update(JSON.stringify({ mode, day, policy, rows: list.map(r => [r.credential_id,r.day_key,r.user_id,r.source,r.eligible_count,r.ratio_bps,r.amount,r.status,r.error_code,r.alreadySettled]) })).digest("hex");
      const result = { list, hasMore: rows.length > MAX_BATCH, token, date: day, totalAmount, rewardsEnabled: policy.rewardsEnabled };
      if (!execute) throw new PreviewRollback(result);
      if (token !== body.token) throw new CredentialContributeError("结算数据已变化，请重新预览", 409);
      return result;
    });
  } catch (error) {
    if (error instanceof PreviewRollback) return error.result;
    throw error;
  }
}
export const previewRewardBatch = (input: unknown) => runRewardBatch(getAppDb(), input);
export const grantHistoricalRewards = (input: unknown) => runRewardBatch(getAppDb(), input, true);

export async function readUserRewardHistory(db: DbClient, userId: string, rawOffset: unknown, rawLimit: unknown, rawSource?: unknown) {
  const { offset, limit } = normalizePagination(rawOffset, rawLimit);
  const source = typeof rawSource==="string" && ["kg","kg-lite","wy","qq","migu","fivesing","qianqian"].includes(rawSource) ? rawSource : null;
  const where=" WHERE user_id=? AND status='granted'"+(source?" AND source=?":"");
  const params=source?[userId,source]:[userId];
  const total = await db.queryOne<{ total: number }>("SELECT COUNT(*) total FROM music_credential_reward_logs"+where, params);
  const list = await db.query<RewardRow>("SELECT credential_id,day_key,source,eligible_count,ratio_bps,amount,status,created_at,updated_at FROM music_credential_reward_logs"+where+" ORDER BY day_key DESC,credential_id LIMIT ? OFFSET ?", [...params,limit,offset]);
  return {...buildPaginatedList(list,total?.total,offset,limit),sourceFilter:source};
}
export const getUserRewardHistory = (userId: string, offset: unknown, limit: unknown, source?:unknown) => readUserRewardHistory(getAppDb(), userId, offset, limit,source);
