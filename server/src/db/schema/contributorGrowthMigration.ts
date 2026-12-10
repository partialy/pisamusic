import type { DbTransaction } from "../core/types";
import { beijingDay } from "../system/credentialContributionPolicyStore";

/** Only run at V37 migration, before business writers start. All DML is one transaction. */
export async function migrateContributorGrowth(tx: DbTransaction, now = Date.now()) {
  const today = beijingDay(now);
  const bad = await tx.queryOne("SELECT d.credential_id FROM music_credential_daily_stats d JOIN users u ON u.id=d.user_id WHERE d.rewardable_count<0 OR d.rewardable_count>900719925474 OR LENGTH(d.day_key)<>10 OR d.day_key>? LIMIT 1", [today]);
  if (bad) throw new Error("历史贡献统计超出成长值迁移范围");
  const ignore = tx.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE";
  await tx.execute(ignore + " INTO music_credential_growth_daily_stats (credential_id,day_key,user_id,source,request_count,ratio_bps,settled_count,settled_growth_units,settled_at,created_at,updated_at) SELECT d.credential_id,d.day_key,d.user_id,d.source,d.rewardable_count,10000,CASE WHEN d.day_key<? THEN d.rewardable_count ELSE 0 END,CASE WHEN d.day_key<? THEN d.rewardable_count*10000 ELSE 0 END,CASE WHEN d.day_key<? THEN ? ELSE NULL END,d.updated_at,? FROM music_credential_daily_stats d JOIN users u ON u.id=d.user_id", [today,today,today,now,now]);
  const mismatch = await tx.queryOne("SELECT d.credential_id FROM music_credential_daily_stats d JOIN users u ON u.id=d.user_id JOIN music_credential_growth_daily_stats g ON g.credential_id=d.credential_id AND g.day_key=d.day_key WHERE g.user_id<>d.user_id OR g.request_count<d.rewardable_count LIMIT 1");
  if (mismatch) throw new Error("历史贡献归属不一致");
  const totals = await tx.query<{user_id:string; requests:number; units:number; last_at:number|null}>("SELECT g.user_id,SUM(g.settled_count) requests,SUM(g.settled_growth_units) units,MAX(g.settled_at) last_at FROM music_credential_growth_daily_stats g JOIN users u ON u.id=g.user_id GROUP BY g.user_id");
  for (const row of totals) {
    const requests=Number(row.requests), units=Number(row.units);
    if (!Number.isSafeInteger(requests) || !Number.isSafeInteger(units)) throw new Error("历史成长值累计溢出");
    await tx.execute(ignore + " INTO music_contributor_growth (user_id,total_request_count,growth_value_units,last_settled_at,created_at,updated_at) VALUES(?,?,?,?,?,?)",[row.user_id,requests,units,row.last_at,now,now]);
  }
  await tx.execute(ignore + " INTO music_contributor_growth (user_id,total_request_count,growth_value_units,last_settled_at,created_at,updated_at) SELECT c.user_id,0,0,NULL,c.became_at,? FROM music_contributors c JOIN users u ON u.id=c.user_id", [now]);
  await tx.execute(ignore + " INTO music_contributor_growth_policies (day_key,ratio_bps,created_at,updated_at) VALUES(?,?,?,?)",["0000-00-00",10000,now,now]);
}
