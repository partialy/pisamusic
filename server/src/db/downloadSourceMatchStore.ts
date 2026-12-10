import { getAppDb } from "./appDb";
import type { ScoredMatchCandidate } from "../services/musicLinks/downloadFallback/types";

export async function readDownloadSourceMatches(key: string): Promise<ScoredMatchCandidate[] | undefined> {
  const db = getAppDb();
  const row = await db.queryOne<{candidate_json:string;expires_at:number}>(
    "SELECT candidate_json,expires_at FROM download_source_match_cache WHERE cache_key=?",[key]);
  if (!row || Number(row.expires_at) <= Date.now()) return;
  const matches: unknown = JSON.parse(row.candidate_json);
  return Array.isArray(matches) && matches.length ? matches as ScoredMatchCandidate[] : undefined;
}

export async function writeDownloadSourceMatches(key: string, matches: ScoredMatchCandidate[], ttlSec: number) {
  if (!matches.length) return;
  const db = getAppDb();
  const sql = db.dialect === "mysql"
    ? "INSERT INTO download_source_match_cache (cache_key,candidate_json,expires_at) VALUES (?,?,?) ON DUPLICATE KEY UPDATE candidate_json=VALUES(candidate_json),expires_at=VALUES(expires_at)"
    : "INSERT INTO download_source_match_cache (cache_key,candidate_json,expires_at) VALUES (?,?,?) ON CONFLICT(cache_key) DO UPDATE SET candidate_json=excluded.candidate_json,expires_at=excluded.expires_at";
  await db.execute(sql,[key,JSON.stringify(matches.slice(0,2)),Date.now()+ttlSec*1000]);
  // 缓存可重建，按写入机会清理少量过期记录，避免维护任务额外开销。
  await db.execute("DELETE FROM download_source_match_cache WHERE cache_key IN (SELECT cache_key FROM (SELECT cache_key FROM download_source_match_cache WHERE expires_at <= ? ORDER BY expires_at LIMIT 100) AS expired)",[Date.now()]);
}
