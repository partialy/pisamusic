import { getAppDb } from "./appDb";
import type { DbClient, SqlValue } from "./core/types";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";

export type LinkLogStatus = "processing" | "success" | "failed" | "rejected" | "interrupted";
export type LinkLogCredentialSummary = {
  id: string;
  name: string | null;
  source: string | null;
};
export type LinkLogRow = {
  id: string; created_at: number; completed_at: number | null; duration_ms: number | null;
  user_id: string | null; device_id: string | null; device_kind: string | null; client_ip: string | null;
  source: string | null; song_id: string | null; purpose: string; requested_quality: string | null;
  effective_quality: string | null; cache_status: string | null; cache_hit: number | null; cache_key: string | null; operation_id: string | null;
  status: LinkLogStatus; http_status: number | null; error_stage: string | null; error_code: string | null;
  error_message: string | null; media_url: string | null; trace_json: string | null; response_json: string | null;
  credential_id: string | null;
};
const fields = ["completed_at","duration_ms","user_id","device_id","device_kind","client_ip","source","song_id","purpose","requested_quality","effective_quality","cache_status","cache_hit","cache_key","operation_id","status","http_status","error_stage","error_code","error_message","media_url","trace_json","response_json","credential_id"] as const;

export function parseLinkLogCredentialIds(raw: string | null | undefined): string[] {
  if (!raw || raw === "no") return [];
  return raw.split(",").map(item => item.trim()).filter(Boolean);
}

async function resolveCredentialMap(ids: string[], db: DbClient): Promise<Map<string, LinkLogCredentialSummary>> {
  const realIds = [...new Set(ids.filter(id => id !== "no" && id !== "anonymous"))];
  if (!realIds.length) return new Map();
  try {
    const rows = await db.query<{ id: string; name: string; source: string }>(
      "SELECT id,name,source FROM music_source_credentials WHERE id IN (" + realIds.map(() => "?").join(",") + ")",
      realIds,
    );
    return new Map(rows.map(row => [row.id, { id: row.id, name: row.name, source: row.source }]));
  } catch {
    return new Map();
  }
}

function hydrateCredentials(raw: string | null | undefined, map: Map<string, LinkLogCredentialSummary>): LinkLogCredentialSummary[] {
  return parseLinkLogCredentialIds(raw).map(id => {
    if (id === "anonymous") return { id: "anonymous", name: "匿名回源", source: null };
    return map.get(id) ?? { id, name: null, source: null };
  });
}

export async function insertMusicLinkLog(row: Pick<LinkLogRow,"id"|"created_at"|"source"|"purpose"|"client_ip"|"device_kind">, db: DbClient = getAppDb()) {
  await db.execute("INSERT INTO music_link_logs(id,created_at,source,purpose,client_ip,device_kind,status) VALUES(?,?,?,?,?,?,'processing')", [row.id,row.created_at,row.source,row.purpose,row.client_ip,row.device_kind]);
}
export async function finishMusicLinkLog(row: LinkLogRow, db: DbClient = getAppDb()) {
  return db.execute("UPDATE music_link_logs SET " + fields.map(key => key+"=?").join(",") + " WHERE id=? AND (status='processing' OR (status='interrupted' AND completed_at IS NULL))", [...fields.map(key=>row[key]),row.id]);
}
export type LinkLogQuery = { from: number; to: number; offset?: unknown; limit?: unknown; source?: string; purpose?: string; status?: string; deviceKind?: string; userId?: string; deviceId?: string; songId?: string; id?: string; cacheStatus?: string; credentialId?: string; keyword?: string };
function credentialMatchSql(dialect: DbClient["dialect"]): string {
  return dialect === "mysql"
    ? "(credential_id=? OR CONCAT(',',COALESCE(credential_id,''),',') LIKE ? ESCAPE '!')"
    : "(credential_id=? OR (',' || COALESCE(credential_id,'') || ',') LIKE ? ESCAPE '!')";
}
function escapeLike(value: string): string {
  return value.replace(/[!%_]/g, "!$&");
}
function filter(q: LinkLogQuery, dialect: DbClient["dialect"]) {
  const parts = ["created_at>=?","created_at<?"]; const args: SqlValue[] = [q.from,q.to];
  const keys = {source:"source",purpose:"purpose",status:"status",deviceKind:"device_kind",userId:"user_id",deviceId:"device_id",songId:"song_id",id:"id",cacheStatus:"cache_status"} as const;
  for (const key of Object.keys(keys) as (keyof typeof keys)[]) {
    if (q[key]) { parts.push(keys[key]+"=?"); args.push(q[key]!); }
  }
  if (q.credentialId) {
    parts.push(credentialMatchSql(dialect));
    args.push(q.credentialId, `%,${escapeLike(q.credentialId)},%`);
  }
  if (q.keyword) {
    parts.push(`(user_id=? OR device_id=? OR song_id=? OR id=? OR ${credentialMatchSql(dialect)})`);
    args.push(q.keyword, q.keyword, q.keyword, q.keyword, q.keyword, `%,${escapeLike(q.keyword)},%`);
  }
  return { where: " WHERE "+parts.join(" AND "), args };
}
export async function listMusicLinkLogs(q: LinkLogQuery, db: DbClient = getAppDb()) {
  const {offset,limit}=normalizePagination(q.offset,q.limit);
  const {where,args}=filter(q, db.dialect);
  const total=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM music_link_logs"+where,args);
  const list=await db.query<Omit<LinkLogRow,"media_url"|"trace_json"|"response_json">>("SELECT id,created_at,"+fields.filter(k=>!["media_url","trace_json","response_json"].includes(k)).join(",")+" FROM music_link_logs"+where+" ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",[...args,limit,offset]);
  const ids=[...new Set(list.map(row=>row.user_id).filter((id):id is string=>Boolean(id)))];
  const allCredIds = list.flatMap(row => parseLinkLogCredentialIds(row.credential_id));
  const [users, credMap] = await Promise.all([
    ids.length ? db.query<{id:string;username:string}>("SELECT id,username FROM users WHERE id IN ("+ids.map(()=>"?").join(",")+")",ids) : Promise.resolve([]),
    resolveCredentialMap(allCredIds, db),
  ]);
  const names=new Map(users.map(user=>[user.id,user.username]));
  return buildPaginatedList(
    list.map(row=>({
      ...row,
      user_name: row.user_id ? names.get(row.user_id) ?? null : null,
      credentials: hydrateCredentials(row.credential_id, credMap),
    })),
    total?.total,
    offset,
    limit,
  );
}
export async function getMusicLinkLog(id: string, db: DbClient = getAppDb()) {
  const row=await db.queryOne<LinkLogRow>("SELECT * FROM music_link_logs WHERE id=?",[id]);
  if(!row) return null;
  const [user, credMap] = await Promise.all([
    row.user_id ? db.queryOne<{username:string}>("SELECT username FROM users WHERE id=?",[row.user_id]) : Promise.resolve(null),
    resolveCredentialMap(parseLinkLogCredentialIds(row.credential_id), db),
  ]);
  return {
    ...row,
    user_name: user?.username ?? null,
    credentials: hydrateCredentials(row.credential_id, credMap),
  };
}
export async function countMusicLinkLogsBefore(cutoff: number, db: DbClient = getAppDb()) {
  const row=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM music_link_logs WHERE created_at<? AND status<>'processing'",[cutoff]);
  return Number(row?.total??0);
}
export async function deleteMusicLinkLogBatch(cutoff: number, limit=500, db: DbClient = getAppDb()) {
  const rows=await db.query<{id:string}>("SELECT id FROM music_link_logs WHERE created_at<? AND status<>'processing' ORDER BY created_at,id LIMIT ?",[cutoff,limit]);
  if (!rows.length) return 0;
  return (await db.execute("DELETE FROM music_link_logs WHERE created_at<? AND status<>'processing' AND id IN ("+rows.map(()=>"?").join(",")+")",[cutoff,...rows.map(r=>r.id)])).affectedRows;
}
export async function markStaleMusicLinkLogs(cutoff: number, db: DbClient = getAppDb(), activeIds: ReadonlySet<string> = new Set()) {
  const rows=(await db.query<{id:string}>("SELECT id FROM music_link_logs WHERE created_at<? AND status='processing' ORDER BY created_at,id LIMIT 500",[cutoff])).filter(row=>!activeIds.has(row.id));
  if (!rows.length) return 0;
  return (await db.execute("UPDATE music_link_logs SET status='interrupted',error_message='请求长时间未完成，疑似中断' WHERE status='processing' AND created_at<? AND id IN ("+rows.map(()=>"?").join(",")+")",[cutoff,...rows.map(r=>r.id)])).affectedRows;
}
export async function summarizeMusicLinkLogs(q: LinkLogQuery, db: DbClient = getAppDb()) {
  const {where,args}=filter(q, db.dialect);
  const rows=await db.query<{status:string;cache_hit:number|null;total:number}>("SELECT status,cache_hit,COUNT(*) AS total FROM music_link_logs"+where+" GROUP BY status,cache_hit",args);
  return rows;
}
