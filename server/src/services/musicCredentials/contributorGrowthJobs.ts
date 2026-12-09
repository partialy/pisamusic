import type { DbClient, DbTransaction } from "../../db/core/types";
import { cleanupGrowthUsage, growthCutoff, settleGrowthBatch } from "../../db/musicContributorGrowthStore";
import { DAY_MS, nextDailyRunAt, readContributionPolicy, type ContributionPolicy } from "../../db/system/credentialContributionPolicyStore";
import type { TaskHandler } from "../scheduledTasks/types";

export const GROWTH_SETTLE_TASK="credential-contribution-growth-settle";
export async function ensureGrowthTask(db:DbClient) {
  const now=Date.now();
  const insert=db.dialect==="mysql"?"INSERT IGNORE":"INSERT OR IGNORE";
  await db.execute(insert+" INTO scheduled_tasks (id,type,name,config_json,schedule_type,interval_ms,enabled,status,next_run_at,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,1,'waiting',?,1,?,?)",[GROWTH_SETTLE_TASK,"CREDENTIAL_GROWTH_SETTLEMENT","萤火成长值结算","{}","fixed",DAY_MS,now,now,now]);
  // A restarted instance may find a paused legacy/manual state. Do not steal a running lease.
  await db.execute("UPDATE scheduled_tasks SET enabled=1,status='waiting',next_run_at=?,updated_at=? WHERE id=? AND status IN ('paused','stopped','completed','failed') AND lease_owner IS NULL",[now,now,GROWTH_SETTLE_TASK]);
  const cutoff=await growthCutoff(db,now);
  const pending=await db.queryOne("SELECT g.credential_id FROM music_credential_growth_daily_stats g JOIN users u ON u.id=g.user_id WHERE g.day_key<? AND g.request_count>g.settled_count LIMIT 1",[cutoff]);
  if(pending) await db.execute("UPDATE scheduled_tasks SET next_run_at=?,updated_at=? WHERE id=? AND status='waiting' AND lease_owner IS NULL AND (next_run_at IS NULL OR next_run_at>?)",[now,now,GROWTH_SETTLE_TASK,now]);
}
export async function syncGrowthTaskSchedule(tx:DbTransaction,policy:ContributionPolicy,now:number) {
  const cutoff=await growthCutoff(tx,now);
  const pending=await tx.queryOne("SELECT g.credential_id FROM music_credential_growth_daily_stats g JOIN users u ON u.id=g.user_id WHERE g.day_key<? AND g.request_count>g.settled_count LIMIT 1",[cutoff]);
  await tx.execute("UPDATE scheduled_tasks SET next_run_at=?,updated_at=? WHERE id=? AND status='waiting' AND lease_owner IS NULL",[pending?now:nextDailyRunAt(now,policy.recheckHour),now,GROWTH_SETTLE_TASK]);
}
export function growthSettlementHandler(db:DbClient):TaskHandler {
  return async (_task,signal)=>{
    const now=Date.now();
    let settled=0,requests=0,units=0,hasMore=false;
    try {
      for(let batch=0;batch<10 && !signal.aborted;batch++){
        const result=await settleGrowthBatch(db,now);
        settled+=result.settled;requests+=result.requests;units+=result.units;hasMore=result.hasMore;
        if(!hasMore) break;
      }
      if(signal.aborted) throw new Error("成长值结算已中断");
      const finish=Date.now(), policy=await readContributionPolicy(db);
      return {success:true,detail:{settled,requests,units,hasMore},nextDelayMs:hasMore?60000:Math.max(1000,nextDailyRunAt(finish,policy.recheckHour)-finish),commit:async tx=>{await cleanupGrowthUsage(tx,finish);}};
    } catch {
      return {success:false,detail:{settled,requests,units,reason:"成长值结算未完成，稍后重试"},nextDelayMs:60000};
    }
  };
}
