import type { DbTransaction } from "./core/types";
import { ensureGrowthLedger } from "./musicContributorGrowthStore";

export const ACTIVE_CONTRIBUTION = "c.review_status='approved' AND c.manual_disabled=0 AND c.withdrawn_at IS NULL AND m.enabled=1 AND m.status<>'invalid'";
const CREDENTIAL_JOIN = "music_credential_contributions c JOIN music_source_credentials m ON m.id=c.credential_id";

export async function readContributorIdentity(tx: DbTransaction, userId: string, _now = Date.now()) {
  return Boolean(await tx.queryOne(`SELECT c.credential_id FROM ${CREDENTIAL_JOIN} WHERE c.user_id=? AND ${ACTIVE_CONTRIBUTION} LIMIT 1`, [userId]));
}

export function lockContributionUser(tx: DbTransaction, userId: string) {
  return tx.queryOne("SELECT id FROM users WHERE id=?" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [userId]);
}

export async function syncContributorCounts(tx: DbTransaction, userId: string, now: number, create: boolean) {
  const count = await tx.queryOne<{ total: number; active: number | null }>(
    `SELECT COUNT(*) total, SUM(CASE WHEN ${ACTIVE_CONTRIBUTION} THEN 1 ELSE 0 END) active
     FROM ${CREDENTIAL_JOIN} WHERE c.user_id=? AND c.withdrawn_at IS NULL AND c.review_status='approved'`, [userId],
  );
  const total = Number(count?.total ?? 0);
  const active = Number(count?.active ?? 0);
  if (create && active > 0) {
    const sql = tx.dialect === "mysql"
      ? "INSERT INTO music_contributors (user_id,became_at,account_count,active_account_count,total_downloads_earned,updated_at) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE account_count=VALUES(account_count),active_account_count=VALUES(active_account_count),updated_at=VALUES(updated_at)"
      : "INSERT INTO music_contributors (user_id,became_at,account_count,active_account_count,total_downloads_earned,updated_at) VALUES(?,?,?,?,?,?) ON CONFLICT(user_id) DO UPDATE SET account_count=excluded.account_count,active_account_count=excluded.active_account_count,updated_at=excluded.updated_at";
    await tx.execute(sql, [userId, now, total, active, 0, now]);
    await ensureGrowthLedger(tx,userId,now);
  } else {
    await tx.execute("UPDATE music_contributors SET account_count=?,active_account_count=?,updated_at=? WHERE user_id=?", [total, active, now, userId]);
  }
}

export async function readContributorSummary(tx: DbTransaction, userId: string, _now = Date.now()) {
  const row = await tx.queryOne<{ became_at: number; account_count: number; total_downloads_earned: number }>(
    "SELECT became_at,account_count,total_downloads_earned FROM music_contributors WHERE user_id=?", [userId],
  );
  const active = await tx.queryOne<{ total: number }>(
    `SELECT COUNT(*) total FROM ${CREDENTIAL_JOIN} WHERE c.user_id=? AND ${ACTIVE_CONTRIBUTION}`, [userId],
  );
  const activeAccountCount = Number(active?.total ?? 0);
  return { isContributor: activeAccountCount > 0, becameAt: row ? Number(row.became_at) : null,
    accountCount: Number(row?.account_count ?? 0), activeAccountCount, totalDownloadsEarned: Number(row?.total_downloads_earned ?? 0) };
}
