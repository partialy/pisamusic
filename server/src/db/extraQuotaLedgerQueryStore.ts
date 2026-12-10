import { getAppDb } from "./appDb";
import type { DbTransaction } from "./core/types";
import { buildPaginatedList } from "../utils/pagination";

export type LedgerFilter = { subjectType?: string; subjectKey?: string; keyword?: string; sourceType?: string; direction?: string; startAt?: number; endAt?: number };
type LedgerRow = {
  id: string; subject_type: string; subject_key: string; username: string | null; display_name: string | null;
  delta: number; balance_after: number; balance_before: number | null; sequence_no: number | null;
  source_type: string; ref_id: string; remark: string; created_at: number; actor: string | null; batch_id: string | null;
};
const from = " FROM song_download_extra_logs l LEFT JOIN song_download_extra_log_meta m ON m.log_id=l.id LEFT JOIN users u ON l.subject_type='user' AND u.id=l.subject_key";
const columns = "l.*,m.sequence_no,m.balance_before,m.actor,m.batch_id,u.username,u.display_name";
function where(filter: LedgerFilter, id?: string) {
  const clauses: string[] = [], params: (string | number)[] = [];
  const add = (clause: string, ...values: (string | number)[]) => { clauses.push(clause); params.push(...values); };
  if (filter.subjectType) add("l.subject_type=?", filter.subjectType);
  if (filter.subjectKey) add("l.subject_key=?", filter.subjectKey);
  if (filter.keyword) {
    const like = "%" + filter.keyword.replace(/[!%_]/g, x => "!" + x) + "%";
    add("(l.subject_key LIKE ? ESCAPE '!' OR u.username LIKE ? ESCAPE '!' OR u.display_name LIKE ? ESCAPE '!' OR l.ref_id LIKE ? ESCAPE '!' OR m.batch_id LIKE ? ESCAPE '!')", like,like,like,like,like);
  }
  if (filter.sourceType) add("l.source_type=?", filter.sourceType);
  if (filter.direction === "income") clauses.push("l.delta>0");
  if (filter.direction === "expense") clauses.push("l.delta<0");
  if (filter.startAt !== undefined) add("l.created_at>=?", filter.startAt);
  if (filter.endAt !== undefined) add("l.created_at<?", filter.endAt);
  if (id) add("l.id=?", id);
  return { sql: clauses.length ? " WHERE " + clauses.join(" AND ") : "", params };
}
function map(row: LedgerRow) {
  return { id: row.id, subjectType: row.subject_type, subjectKey: row.subject_key,
    displayName: row.display_name || row.username || row.subject_key, username: row.username,
    delta: Number(row.delta), balanceBefore: Number(row.balance_before ?? (Number(row.balance_after)-Number(row.delta))),
    balanceAfter: Number(row.balance_after), sourceType: row.source_type, refId: row.ref_id, remark: row.remark,
    createdAt: Number(row.created_at), sequence: row.sequence_no == null ? null : Number(row.sequence_no),
    actor: row.actor || null, batchId: row.batch_id || null, legacy: row.sequence_no == null };
}
export type ExtraLedgerItem = ReturnType<typeof map>;
const order = " ORDER BY l.created_at DESC, COALESCE(m.sequence_no,0) DESC,l.id DESC";
export async function listExtraLedger(filter: LedgerFilter, offset: number, limit: number, db: DbTransaction = getAppDb()) {
  const q = where(filter);
  const total = await db.queryOne<{n:number}>("SELECT COUNT(*) n" + from + q.sql, q.params);
  const rows = await db.query<LedgerRow>("SELECT "+columns+from+q.sql+(filter.subjectType && filter.subjectKey ? " ORDER BY CASE WHEN m.sequence_no IS NULL THEN 0 ELSE 1 END DESC,m.sequence_no DESC,l.created_at DESC,l.id DESC" : order)+" LIMIT ? OFFSET ?", [...q.params,limit,offset]);
  return buildPaginatedList(rows.map(map), total?.n, offset, limit);
}
export async function extraLedgerSummary(filter: LedgerFilter, db: DbTransaction = getAppDb()) {
  const q = where(filter);
  type S = { source_type: string; income: number; expense: number; count: number };
  const rows = await db.query<S>("SELECT l.source_type,COALESCE(SUM(CASE WHEN l.delta>0 THEN l.delta ELSE 0 END),0) income,COALESCE(SUM(CASE WHEN l.delta<0 THEN -l.delta ELSE 0 END),0) expense,COUNT(*) count"+from+q.sql+" GROUP BY l.source_type",q.params);
  const bySource = rows.map(r=>({sourceType:r.source_type,income:Number(r.income),expense:Number(r.expense),count:Number(r.count)}));
  const balanceConditions: string[] = [], balanceParams:(string|number)[]=[];
  if(filter.subjectType){balanceConditions.push("q.subject_type=?");balanceParams.push(filter.subjectType);}
  if(filter.subjectKey){balanceConditions.push("q.subject_key=?");balanceParams.push(filter.subjectKey);}
  if(filter.keyword){
    const like="%"+filter.keyword.replace(/[!%_]/g,x=>"!"+x)+"%";
    balanceConditions.push("(q.subject_key LIKE ? ESCAPE '!' OR u.username LIKE ? ESCAPE '!' OR u.display_name LIKE ? ESCAPE '!')");
    balanceParams.push(like,like,like);
  }
  const balance=await db.queryOne<{n:number}>("SELECT COALESCE(SUM(q.extra_balance),0) n FROM song_download_quota_states q LEFT JOIN users u ON q.subject_type='user' AND u.id=q.subject_key"+(balanceConditions.length?" WHERE "+balanceConditions.join(" AND "):""),balanceParams);
  return { currentBalance:Number(balance?.n??0), income:bySource.reduce((s,r)=>s+r.income,0), expense:bySource.reduce((s,r)=>s+r.expense,0), count:bySource.reduce((s,r)=>s+r.count,0), bySource };
}
export async function getExtraLedgerDetail(id: string, db: DbTransaction = getAppDb()) {
  const q = where({},id);
  const row = await db.queryOne<LedgerRow>("SELECT "+columns+from+q.sql,q.params);
  if (!row) return null;
  const item = map(row);
  const download = item.sourceType === "download_charge" ? await db.queryOne<{id:string;item_count:number;regular_charged_count:number;extra_charged_count:number;platform:string;created_at:number}>(
    "SELECT id,item_count,regular_charged_count,extra_charged_count,platform,created_at FROM song_download_batches WHERE id=? AND subject_type=? AND subject_key=?",[item.refId,item.subjectType,item.subjectKey]) : null;
  return {...item, download};
}
// 对账使用完整历史（不受日期/收支/来源筛选影响）。缺口只报告，不自动生成历史。
export async function reconcileExtraLedger(filter: Pick<LedgerFilter,"subjectType"|"subjectKey">, offset: number, limit: number, db: DbTransaction = getAppDb()) {
  const conditions: string[] = [], params: (string | number)[] = [];
  if(filter.subjectType){conditions.push("s.subject_type=?");params.push(filter.subjectType);}
  if(filter.subjectKey){conditions.push("s.subject_key=?");params.push(filter.subjectKey);}
  const sql = " FROM (SELECT subject_type,subject_key FROM song_download_quota_states UNION SELECT subject_type,subject_key FROM song_download_extra_logs) s" +
    " LEFT JOIN song_download_quota_states q ON q.subject_type=s.subject_type AND q.subject_key=s.subject_key" +
    " LEFT JOIN (SELECT subject_type,subject_key,SUM(delta) net,COUNT(*) log_count FROM song_download_extra_logs GROUP BY subject_type,subject_key) a ON a.subject_type=s.subject_type AND a.subject_key=s.subject_key";
  conditions.push("COALESCE(q.extra_balance,0)<>COALESCE(a.net,0)");
  const w = " WHERE "+conditions.join(" AND ");
  const total = await db.queryOne<{n:number}>("SELECT COUNT(*) n"+sql+w,params);
  const rows = await db.query<{subject_type:string;subject_key:string;balance:number;net:number;log_count:number}>(
    "SELECT s.subject_type,s.subject_key,COALESCE(q.extra_balance,0) balance,COALESCE(a.net,0) net,COALESCE(a.log_count,0) log_count"+sql+w+" ORDER BY s.subject_type,s.subject_key LIMIT ? OFFSET ?",[...params,limit,offset]);
  return buildPaginatedList(rows.map(r=>({subjectType:r.subject_type,subjectKey:r.subject_key,balance:Number(r.balance),ledgerNet:Number(r.net),difference:Number(r.balance)-Number(r.net),logCount:Number(r.log_count)})),total?.n,offset,limit);
}
