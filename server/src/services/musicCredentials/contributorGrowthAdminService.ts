import { randomUUID } from "node:crypto";
import { defaultContributorLevels } from "./contributorLevel";
import { getAppDb } from "../../db/appDb";
import type { DbTransaction, SqlValue } from "../../db/core/types";
import { readGrowthLevels, readGrowthRatio, writeGrowthSettings } from "../../db/system/credentialGrowthPolicyStore";
import { beijingDay, readContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import { shiftBeijingDayKey } from "../../utils/beijingTime";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import { CredentialContributeError } from "./contributeService";

export async function readGrowthSettings(tx:DbTransaction,now=Date.now()) {
  const day=beijingDay(now), tomorrow=shiftBeijingDayKey(now,1);
  const [levels,currentRatioBps,next,policy]=await Promise.all([
    readGrowthLevels(tx),readGrowthRatio(tx,day),
    tx.queryOne<{day_key:string;ratio_bps:number}>("SELECT day_key,ratio_bps FROM music_contributor_growth_policies WHERE day_key>? ORDER BY day_key LIMIT 1",[day]),
    readContributionPolicy(tx),
  ]);
  return {levels,currentRatioBps,pendingRatioBps:next?Number(next.ratio_bps):null,pendingEffectiveDay:next?.day_key??null,nextEffectiveDay:tomorrow,recheckHour:policy.recheckHour};
}
export const getGrowthSettings=()=>readGrowthSettings(getAppDb());
export async function saveGrowthSettings(input:unknown,actor:string) {
  const db=getAppDb(),now=Date.now();
  return db.transaction(async tx=>{
    // Serialize concurrent Admin saves by locking the settings record, including first save.
    const insert=tx.dialect==="mysql"?"INSERT IGNORE":"INSERT OR IGNORE";
    const initial=defaultContributorLevels;
    await tx.execute(insert+" INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?)",["musicCredentials.growth","萤火成长值等级",JSON.stringify({schema:1,levels:initial}),now]);
    await tx.queryOne("SELECT `key` FROM runtime_configs WHERE `key`=?"+(tx.dialect==="mysql"?" FOR UPDATE":""),["musicCredentials.growth"]);
    const before=await readGrowthSettings(tx,now);
    try { await writeGrowthSettings(tx,input,now); }
    catch(error) { if(error instanceof Error && !("code" in error)) throw new CredentialContributeError(error.message); throw error; }
    const after=await readGrowthSettings(tx,now);
    await tx.execute("INSERT INTO music_contributor_growth_audit (id,actor,before_json,after_json,created_at) VALUES(?,?,?,?,?)",[randomUUID(),actor,JSON.stringify(before),JSON.stringify(after),now]);
    return after;
  });
}
export async function getGrowthOverview() {
  const db=getAppDb();
  const [ledger,pending]=await Promise.all([
    db.queryOne<{total:number;requests:number|null;units:number|null}>("SELECT COUNT(*) total,SUM(g.total_request_count) requests,SUM(g.growth_value_units) units FROM music_contributor_growth g JOIN users u ON u.id=g.user_id"),
    db.queryOne<{units:number|null}>("SELECT SUM((g.request_count-g.settled_count)*g.ratio_bps) units FROM music_credential_growth_daily_stats g JOIN users u ON u.id=g.user_id WHERE g.request_count>g.settled_count"),
  ]);
  return {contributors:Number(ledger?.total??0),totalRequestCount:Number(ledger?.requests??0),growthValue:Number(ledger?.units??0)/10000,pendingGrowthValue:Number(pending?.units??0)/10000};
}
export async function getGrowthLogs(query:Record<string,unknown>) {
  const db=getAppDb(),{offset,limit}=normalizePagination(query.offset,query.limit);
  const filters:string[]=[],params:SqlValue[]=[];
  for(const [key,column] of [["userId","g.user_id"],["day","g.day_key"],["source","g.source"]] as const) {
    const v=query[key];
    if(typeof v==="string" && v.trim() && v.length<=64) {filters.push(column+"=?");params.push(v.trim());}
  }
  if(query.status==="settled") filters.push("g.request_count=g.settled_count");
  if(query.status==="pending") filters.push("g.request_count>g.settled_count");
  const where=filters.length?" WHERE "+filters.join(" AND "):"";
  const [rows,total]=await Promise.all([
    db.query("SELECT g.*,u.display_name,u.username FROM music_credential_growth_daily_stats g LEFT JOIN users u ON u.id=g.user_id"+where+" ORDER BY g.day_key DESC,g.credential_id LIMIT ? OFFSET ?",[...params,limit,offset]),
    db.queryOne<{total:number}>("SELECT COUNT(*) total FROM music_credential_growth_daily_stats g"+where,params),
  ]);
  return buildPaginatedList(rows,Number(total?.total??0),offset,limit);
}
export async function getGrowthAudit(query:Record<string,unknown>) {
  const db=getAppDb(),{offset,limit}=normalizePagination(query.offset,query.limit);
  const [rows,total]=await Promise.all([
    db.query("SELECT id,actor,before_json,after_json,created_at FROM music_contributor_growth_audit ORDER BY created_at DESC,id LIMIT ? OFFSET ?",[limit,offset]),
    db.queryOne<{total:number}>("SELECT COUNT(*) total FROM music_contributor_growth_audit"),
  ]);
  return buildPaginatedList(rows,Number(total?.total??0),offset,limit);
}
