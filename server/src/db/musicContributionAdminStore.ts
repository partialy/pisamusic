import type { DbTransaction, SqlValue } from "./core/types";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

const views = {
  submissions: ["music_credential_submissions", "t.id,t.user_id,t.credential_id,t.source,t.decision,t.reason,t.created_at,t.updated_at", "t.updated_at DESC,t.id"],
  validation: ["music_credential_validation_logs", "t.id,t.credential_id,t.user_id,t.source,t.trigger_type,t.result,t.reason,t.actor,t.detail_json,t.created_at", "t.created_at DESC,t.id"],
  rewards: ["music_credential_reward_logs", "t.credential_id,t.day_key,t.user_id,t.source,t.eligible_count,t.ratio_bps,t.amount,t.status,t.error_code,t.updated_at", "t.day_key DESC,t.credential_id"],
  people: ["music_contributors", "t.user_id,t.became_at,t.account_count,t.active_account_count,t.total_downloads_earned,t.updated_at", "t.became_at DESC,t.user_id"],
} as const;
export type ContributionAdminView = keyof typeof views;

export async function readContributionAdminPage(tx: DbTransaction, key: ContributionAdminView, query: Record<string, unknown>) {
  const [table, columns, sort] = views[key];
  const { limit, offset } = normalizePagination(query.offset, query.limit);
  const filters: string[] = [];
  const params: SqlValue[] = [];
  const use = (column: string, value: unknown) => {
    if (typeof value !== "string" || value.length < 1 || value.length > 64) return;
    filters.push(column + "=?");
    params.push(value);
  };
  use("t.user_id", query.userId);
  if (key !== "people") use("t.source", query.source);
  if (key === "submissions") use("t.decision", query.status);
  if (key === "validation") {
    use("t.result", query.status);
    use("t.trigger_type", query.trigger);
  }
  if (key === "rewards") {
    use("t.status", query.status);
    use("t.day_key", query.day);
  }
  const where = filters.length ? " WHERE " + filters.join(" AND ") : "";
  const [rows, count] = await Promise.all([
    tx.query(`SELECT ${columns},u.username,u.display_name FROM ${table} t LEFT JOIN users u ON u.id=t.user_id${where} ORDER BY ${sort} LIMIT ? OFFSET ?`, [...params, limit, offset]),
    tx.queryOne<{ total: number }>(`SELECT COUNT(*) total FROM ${table} t${where}`, params),
  ]);
  return buildPaginatedList(rows, Number(count?.total ?? 0), offset, limit);
}

export async function readContributionValidationLogById(tx: DbTransaction, id: string) {
  const row = await tx.queryOne<Record<string, unknown>>(
    "SELECT t.id,t.credential_id,t.user_id,t.source,t.trigger_type,t.result,t.reason,t.actor,t.detail_json,t.created_at,u.username,u.display_name FROM music_credential_validation_logs t LEFT JOIN users u ON u.id=t.user_id WHERE t.id=?",
    [id],
  );
  if (!row) return null;
  let detail: unknown = null;
  if (typeof row.detail_json === "string" && row.detail_json) {
    try { detail = JSON.parse(row.detail_json); } catch { detail = null; }
  }
  return { ...row, detail };
}
