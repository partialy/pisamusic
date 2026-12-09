import test from "node:test";
import assert from "node:assert/strict";
import { openSqliteClient } from "./core/sqliteClient";
import { CREATE_SQL } from "./appDb";
import { migrateContributorGrowth } from "./schema/contributorGrowthMigration";
import { cleanupGrowthUsage, readContributorGrowth, settleGrowthBatch } from "./musicContributorGrowthStore";
import { recordContributionUsage, settleContributionInTx } from "./musicContributionRewardStore";
import { syncContributorCounts } from "./musicContributorStore";
import { beijingDay, dayAt, DAY_MS, writeContributionPolicy, contributionDefaults } from "./system/credentialContributionPolicyStore";
import { writeGrowthSettings } from "./system/credentialGrowthPolicyStore";
import { defaultContributorLevels, resolveContributorLevel, validateContributorLevels } from "../services/musicCredentials/contributorLevel";
import { ensureGrowthTask } from "../services/musicCredentials/contributorGrowthJobs";
import { ScheduledTaskStore } from "./scheduledTaskStore";

async function fixture() {
 const db=openSqliteClient(":memory:");
 for(const stmt of CREATE_SQL.split(";")) if(stmt.trim()) await db.execute(stmt);
 const now=Date.now(), user="growth-u", credential="growth-c";
 await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",[user,"growth@example.invalid",user,"hash","","default",now,now]);
 await db.execute("INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",[credential,"kg","test","synthetic",1,"healthy",0,1,0,0,0,now,now,user,credential]);
 await db.execute("INSERT INTO music_credential_contributions VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",[credential,user,"kg","approved","auto","passed",now+DAY_MS,now+DAY_MS,now,0,0,null,now]);
 return {db,now,user,credential};
}
test("growth history initializes at 1:1, leaves today pending and is idempotent",async()=>{
 const {db,now,user,credential}=await fixture();
 try{
  await db.execute("INSERT INTO music_contributors VALUES(?,?,?,?,?,?)",[user,now,1,1,27,now]);
  for(const [day,count] of [[beijingDay(now-DAY_MS),150],[beijingDay(now),3]] as const)
   await db.execute("INSERT INTO music_credential_daily_stats VALUES(?,?,?,?,?,?)",[credential,day,user,"kg",count,now]);
  await db.transaction(tx=>migrateContributorGrowth(tx,now));
  await db.transaction(tx=>migrateContributorGrowth(tx,now));
  const g=await readContributorGrowth(db,user);
  assert.equal(g?.totalRequestCount,150); assert.equal(g?.growthValue,150);assert.equal(g?.level,2);assert.equal(g?.totalDownloadsEarned,27);
  assert.equal((await db.queryOne<{settled_count:number}>("SELECT settled_count FROM music_credential_growth_daily_stats WHERE day_key=?",[beijingDay(now)]))?.settled_count,0);
 }finally{await db.close();}
});
test("growth counts once with rewards disabled and compensates late requests, hides nothing in ledger",async()=>{
 const {db,now,user,credential}=await fixture();
 try{
  await db.transaction(tx=>syncContributorCounts(tx,user,now,true));
  assert.equal((await readContributorGrowth(db,user))?.level,1);
  const previous=dayAt(beijingDay(now-DAY_MS),12), usage={credentialId:credential,revision:1,occurredAt:previous};
  await recordContributionUsage(db,"first",usage);await recordContributionUsage(db,"first",usage);
  assert.equal(await db.queryOne("SELECT * FROM music_credential_daily_stats"),null);
  const settlement=dayAt(beijingDay(now),4);
  assert.equal((await settleGrowthBatch(db,settlement-1)).settled,0);
  assert.equal((await settleGrowthBatch(db,settlement)).settled,1);
  assert.equal((await readContributorGrowth(db,user))?.growthValue,1);
  await recordContributionUsage(db,"late",usage);
  await db.execute("UPDATE music_source_credentials SET enabled=0 WHERE id=?",[credential]);
  await settleGrowthBatch(db,settlement);await settleGrowthBatch(db,settlement);
  assert.equal((await readContributorGrowth(db,user))?.growthValue,2);
  await db.transaction(tx=>cleanupGrowthUsage(tx,now+8*DAY_MS));
  assert.equal(await db.queryOne("SELECT * FROM music_credential_usage_events"),null);
  await ensureGrowthTask(db);
  const store=new ScheduledTaskStore(db), task=await store.read("credential-contribution-growth-settle");
  assert.equal(task?.enabled,1);assert.equal(await store.delete(task!.id,task!.revision),false);assert.equal(await store.control(task!.id,task!.revision,"pause"),false);
 }finally{await db.close();}
});
test("growth ratio takes effect next Beijing day, daily snapshot and reward ledger remain independent",async()=>{
 const {db,now,user,credential}=await fixture();
 try{
  await db.transaction(async tx=>{
   await syncContributorCounts(tx,user,now,true);
   await writeContributionPolicy(tx,{...contributionDefaults,rewardsEnabled:true},now-2*DAY_MS);
   await writeGrowthSettings(tx,{ratioBps:2500,levels:defaultContributorLevels},now-2*DAY_MS);
  });
  const day=beijingDay(now-DAY_MS), usage={credentialId:credential,revision:1,occurredAt:dayAt(day,0)};
  await recordContributionUsage(db,"reward-first",usage);
  await db.transaction(tx=>settleContributionInTx(tx,{credential_id:credential,day_key:day,user_id:user,source:"kg"},dayAt(beijingDay(now),4)));
  await recordContributionUsage(db,"reward-late",usage);
  assert.equal((await db.queryOne<{rewardable_count:number}>("SELECT rewardable_count FROM music_credential_daily_stats"))?.rewardable_count,1);
  await settleGrowthBatch(db,dayAt(beijingDay(now),4));
  assert.equal((await readContributorGrowth(db,user))?.growthValue,0.5);
  assert.equal((await readContributorGrowth(db,user))?.totalRequestCount,2);
 }finally{await db.close();}
});
test("level dynamic thresholds, max level and validation",()=>{
 assert.equal(resolveContributorLevel(1000000,defaultContributorLevels).level,2);
 assert.equal(resolveContributorLevel(2000000000,defaultContributorLevels).progress,1);
 assert.equal(resolveContributorLevel(2000000000,defaultContributorLevels).nextLevel,null);
 assert.throws(()=>validateContributorLevels([{level:1,name:"x",requiredGrowth:1}]));
 assert.throws(()=>validateContributorLevels([{level:1,name:"x",requiredGrowth:0},{level:2,name:"x",requiredGrowth:0}]));
});
