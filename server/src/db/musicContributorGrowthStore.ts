import type { DbClient, DbTransaction } from "./core/types";
import { growthInt, growthProduct, GROWTH_SCALE, resolveContributorLevel } from "../services/musicCredentials/contributorLevel";
import { readGrowthLevels, readGrowthRatio } from "./system/credentialGrowthPolicyStore";
import { beijingDay, DAY_MS, dayAt, readContributionPolicy } from "./system/credentialContributionPolicyStore";
const lock=(tx:DbTransaction)=>tx.dialect==="mysql"?" FOR UPDATE":"";
const ignore=(tx:DbTransaction)=>tx.dialect==="mysql"?"INSERT IGNORE":"INSERT OR IGNORE";
export async function ensureGrowthLedger(tx:DbTransaction,userId:string,now:number) {
  await tx.execute(ignore(tx)+" INTO music_contributor_growth (user_id,total_request_count,growth_value_units,last_settled_at,created_at,updated_at) VALUES(?,0,0,NULL,?,?)",[userId,now,now]);
}
type DailyGrowth={credential_id:string;day_key:string;user_id:string;source:string;request_count:number;ratio_bps:number;settled_count:number;settled_growth_units:number};
export async function recordGrowthUsage(tx:DbTransaction, credentialId:string, userId:string, source:string, occurredAt:number) {
  const day=beijingDay(occurredAt);
  const ratio=await readGrowthRatio(tx,day);
  await tx.execute(ignore(tx)+" INTO music_credential_growth_daily_stats (credential_id,day_key,user_id,source,request_count,ratio_bps,settled_count,settled_growth_units,settled_at,created_at,updated_at) VALUES(?,?,?,?,0,?,0,0,NULL,?,?)",[credentialId,day,userId,source,ratio,occurredAt,occurredAt]);
  const row=await tx.queryOne<DailyGrowth>("SELECT * FROM music_credential_growth_daily_stats WHERE credential_id=? AND day_key=?"+lock(tx),[credentialId,day]);
  if(!row || row.user_id!==userId || row.source!==source) throw new Error("成长值请求归属不一致");
  const next=growthInt(growthInt(row.request_count)+1);
  growthProduct(next,growthInt(row.ratio_bps));
  await tx.execute("UPDATE music_credential_growth_daily_stats SET request_count=?,updated_at=? WHERE credential_id=? AND day_key=?",[next,occurredAt,credentialId,day]);
}
export async function growthCutoff(tx:DbTransaction,now:number) {
  const p=await readContributionPolicy(tx), today=beijingDay(now);
  return now<dayAt(today,p.recheckHour)?beijingDay(dayAt(today,0)-1):today;
}
export async function settleGrowthBatch(db:DbClient,now=Date.now(),limit=100) {
  const cutoff=await growthCutoff(db,now);
  const candidates=await db.query<DailyGrowth>("SELECT g.* FROM music_credential_growth_daily_stats g JOIN users u ON u.id=g.user_id WHERE g.day_key<? AND g.request_count>g.settled_count ORDER BY g.day_key,g.credential_id LIMIT ?",[cutoff,limit]);
  let settled=0, requests=0, units=0;
  for(const candidate of candidates) {
    const delta=await db.transaction(async tx=>{
      if(!await tx.queryOne("SELECT id FROM users WHERE id=?"+lock(tx),[candidate.user_id])) return null;
      const row=await tx.queryOne<DailyGrowth>("SELECT * FROM music_credential_growth_daily_stats WHERE credential_id=? AND day_key=?"+lock(tx),[candidate.credential_id,candidate.day_key]);
      if(!row || row.user_id!==candidate.user_id) return null;
      const count=growthInt(row.request_count)-growthInt(row.settled_count);
      if(count<=0) return null;
      const increment=growthProduct(count,growthInt(row.ratio_bps));
      await ensureGrowthLedger(tx,row.user_id,now);
      const ledger=await tx.queryOne<{total_request_count:number;growth_value_units:number}>("SELECT total_request_count,growth_value_units FROM music_contributor_growth WHERE user_id=?"+lock(tx),[row.user_id]);
      if(!ledger) throw new Error("成长值账本缺失");
      await tx.execute("UPDATE music_contributor_growth SET total_request_count=?,growth_value_units=?,last_settled_at=?,updated_at=? WHERE user_id=?",[growthInt(growthInt(ledger.total_request_count)+count),growthInt(growthInt(ledger.growth_value_units)+increment),now,now,row.user_id]);
      await tx.execute("UPDATE music_credential_growth_daily_stats SET settled_count=request_count,settled_growth_units=?,settled_at=?,updated_at=? WHERE credential_id=? AND day_key=?",[growthInt(growthInt(row.settled_growth_units)+increment),now,now,row.credential_id,row.day_key]);
      return {count,increment};
    });
    if(delta){settled++;requests+=delta.count;units+=delta.increment;}
  }
  return {settled,requests,units,hasMore:candidates.length===limit};
}
export async function cleanupGrowthUsage(tx:DbTransaction,now:number) {
  // Match exact Beijing day using timestamp range, not other days of the same credential.
  const before=dayAt(beijingDay(now-7*DAY_MS),0);
  const start=tx.dialect==="mysql"?"(TIMESTAMPDIFF(SECOND,'1970-01-01 00:00:00',CONCAT(g.day_key,' 00:00:00'))-28800)*1000":"CAST(strftime('%s',g.day_key || 'T00:00:00+08:00') AS INTEGER)*1000";
  return tx.execute("DELETE FROM music_credential_usage_events WHERE occurred_at<? AND EXISTS (SELECT 1 FROM music_credential_growth_daily_stats g WHERE g.credential_id=music_credential_usage_events.credential_id AND g.user_id=music_credential_usage_events.user_id AND music_credential_usage_events.occurred_at>="+start+" AND music_credential_usage_events.occurred_at<"+start+"+86400000 AND g.request_count=g.settled_count AND NOT EXISTS (SELECT 1 FROM music_credential_daily_stats d LEFT JOIN music_credential_reward_logs r ON r.credential_id=d.credential_id AND r.day_key=d.day_key WHERE d.credential_id=g.credential_id AND d.day_key=g.day_key AND (r.status IS NULL OR r.status='failed')))",[before]);
}
export async function readContributorGrowth(tx:DbTransaction,userId:string) {
  const row=await tx.queryOne<{total_request_count:number;growth_value_units:number;last_settled_at:number|null;total_downloads_earned:number}>("SELECT g.total_request_count,g.growth_value_units,g.last_settled_at,c.total_downloads_earned FROM music_contributor_growth g JOIN music_contributors c ON c.user_id=g.user_id WHERE g.user_id=?",[userId]);
  if(!row) return null;
  const units=growthInt(row.growth_value_units);
  return {...resolveContributorLevel(units,await readGrowthLevels(tx)),growthValue:units/GROWTH_SCALE,totalRequestCount:growthInt(row.total_request_count),totalDownloadsEarned:growthInt(row.total_downloads_earned),lastSettledAt:row.last_settled_at===null?null:Number(row.last_settled_at),recheckHour:(await readContributionPolicy(tx)).recheckHour};
}
export type ContributorGrowth=NonNullable<Awaited<ReturnType<typeof readContributorGrowth>>>;
