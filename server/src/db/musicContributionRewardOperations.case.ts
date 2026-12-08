import { runRewardBatch, readUserRewardHistory } from "../services/musicCredentials/contributionRewardOperations";
import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { initializeDatabase } from "./appDb";
import { readContributorIdentity, syncContributorCounts } from "./musicContributorStore";
import { recordContributionUsage, settleContributionInTx, calculateContributionReward } from "./musicContributionRewardStore";
import { contributionDefaults, writeContributionPolicy, beijingDay, DAY_MS } from "./system/credentialContributionPolicyStore";
import { MusicCredentialStore } from "./musicCredentialStore";
import { activateContribution, insertContributionSubmission, resolveContributionTarget, withdrawContribution, type SubmissionRow } from "./musicContributionStore";

test("contribution identity, withdrawal, and reward ledger are independent of VIP", async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(),"pisa-contribution-test-"));
  process.env.PISA_APP_DB_PATH = path.join(root,"test.db");
  const db = await initializeDatabase();
  const now = Date.now(), yesterday = now-DAY_MS, validUntil = now+DAY_MS;
  const userId = "contributor-fixture";
  await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
    [userId,"contributor@example.invalid","contributor","hash","","default",now,now]);
  for(const id of ["credential-a","credential-b"]){
    await db.execute("INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
      [id,"kg",id,"synthetic",1,"healthy",0,1,0,0,0,yesterday,yesterday,userId,id]);
    await db.execute("INSERT INTO music_credential_contributions VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
      [id,userId,"kg","approved","auto","passed",validUntil,validUntil,yesterday,0,0,null,yesterday]);
  }
  await db.transaction(async tx=>{
    await syncContributorCounts(tx,userId,now,true);
    await writeContributionPolicy(tx,{...contributionDefaults,rewardsEnabled:true},yesterday-2*DAY_MS);
  });
  assert.equal(await readContributorIdentity(db,userId),true);
  const usage={credentialId:"credential-a",revision:1,occurredAt:yesterday};
  for(let i=0;i<19;i++) await recordContributionUsage(db,"evt-"+i,usage);
  await recordContributionUsage(db,"evt-0",usage);
  const day=beijingDay(yesterday);
  assert.equal(Number((await db.queryOne<{rewardable_count:number}>("SELECT rewardable_count FROM music_credential_daily_stats WHERE credential_id=? AND day_key=?",["credential-a",day]))?.rewardable_count),19);
  const store = new MusicCredentialStore(db);
  assert.equal(await store.updateAccount("credential-a",1,{name:"A",enabled:false,priority:0}),true);
  assert.equal(await store.updateAccount("credential-a",2,{name:"A",enabled:true,priority:0}),false);
  assert.equal(await readContributorIdentity(db,userId),true);
  // Existing contributed identities must be released, even after a user withdrawal.
  for (const id of ["credential-a","credential-b"]) {
    await db.execute("INSERT INTO music_credential_identities (source,fingerprint,credential_id,user_id) VALUES(?,?,?,?)", ["kg",id,id,userId]);
  }
  await insertContributionSubmission(db, {
    id:"approved-b",user_id:userId,credential_id:"credential-b",source:"kg",idempotency_key:"approved-b",
    fingerprint:"credential-b",base_revision:null,decision:"approved",reason:null,candidate_encrypted:null,created_at:yesterday,updated_at:yesterday,
  });
  assert.equal(await db.transaction(tx=>withdrawContribution(tx,userId,"credential-b",now)),true);
  assert.ok(await store.read("credential-b"));
  assert.ok(await db.queryOne("SELECT * FROM music_credential_identities WHERE credential_id=?",["credential-b"]));
  await insertContributionSubmission(db, {
    id:"pending-b",user_id:userId,credential_id:"credential-b",source:"kg",idempotency_key:"pending-b",
    fingerprint:"credential-b",base_revision:2,decision:"pending",reason:null,candidate_encrypted:"pending-secret",created_at:now,updated_at:now,
  });
  await db.execute("INSERT INTO scheduled_tasks (id,type,name,config_json,resource_key,schedule_type,enabled,status,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
    ["task-b","credential_refresh","task","{}","credential:credential-b","interval",1,"idle",1,now,now]);
  await db.execute("INSERT INTO scheduled_task_runs (id,task_id,started_at,outcome) VALUES(?,?,?,?)",["run-b","task-b",now,"success"]);
  assert.equal(await store.deleteAccount("credential-b"),true);
  assert.equal(await store.readSecret("credential-b"),null);
  assert.equal(await store.read("credential-b"),null);
  assert.equal(await db.queryOne("SELECT * FROM music_credential_identities WHERE credential_id=?",["credential-b"]),null);
  assert.equal(await db.queryOne("SELECT * FROM music_credential_contributions WHERE credential_id=?",["credential-b"]),null);
  assert.equal(await db.queryOne("SELECT * FROM scheduled_tasks WHERE id=?",["task-b"]),null);
  assert.equal(await db.queryOne("SELECT * FROM scheduled_task_runs WHERE id=?",["run-b"]),null);
  assert.equal((await db.queryOne<{decision:string}>("SELECT decision FROM music_credential_submissions WHERE id=?",["approved-b"]))?.decision,"approved");
  const pending = await db.queryOne<{decision:string;candidate_encrypted:string|null}>("SELECT decision,candidate_encrypted FROM music_credential_submissions WHERE id=?",["pending-b"]);
  assert.equal(pending?.decision,"withdrawn");
  assert.equal(pending?.candidate_encrypted,null);
  assert.equal(await store.deleteAccount("credential-a"),true);
  assert.equal((await store.list("kg")).length,0);
  assert.equal(await store.deleteAccount("credential-a"),false);
  assert.equal((await resolveContributionTarget(db,"kg",["credential-a","credential-b"])).length,0);
  assert.equal(Number((await db.queryOne<{account_count:number}>("SELECT account_count FROM music_contributors WHERE user_id=?",[userId]))?.account_count),0);
  assert.equal(await readContributorIdentity(db,userId),false);
  const key={credential_id:"credential-a",day_key:day,user_id:userId};
  const settlementNow=now+DAY_MS;
  const reward=await db.transaction(tx=>settleContributionInTx(tx,key,settlementNow));
  assert.deepEqual(reward,{status:"granted",amount:1});
  assert.deepEqual(await db.transaction(tx=>settleContributionInTx(tx,key,settlementNow)),reward);
  const summary=await db.queryOne<{total_downloads_earned:number}>("SELECT total_downloads_earned FROM music_contributors WHERE user_id=?",[userId]);
  assert.equal(Number(summary?.total_downloads_earned),1);
  const vip=await db.queryOne<{vip_enabled:number}>("SELECT vip_enabled FROM users WHERE id=?",[userId]);
  assert.equal(Number(vip?.vip_enabled),0);
  assert.equal(calculateContributionReward(9,1000,null),0);
  assert.equal(calculateContributionReward(100,1000,3),3);
  assert.equal(calculateContributionReward(0,1000,5,2),2);
  assert.equal(calculateContributionReward(100,1000,5,2),5);
  assert.equal(calculateContributionReward(100,1000,3,5),3);
  // 测试今日结算必须实际执行再回滚，不写奖励记录、累计奖励或配额流水。
  const today = beijingDay(now);
  await db.execute("INSERT INTO music_credential_daily_stats (credential_id,day_key,user_id,source,rewardable_count,updated_at) VALUES(?,?,?,?,?,?)", ["credential-a",today,userId,"kg",30,now]);
  const before = await db.queryOne("SELECT * FROM song_download_quota_states WHERE subject_key=?", [userId]);
  const preview = await runRewardBatch(db,{mode:"today"},false,now);
  assert.equal(preview.totalAmount,3);
  assert.equal(await db.queryOne("SELECT * FROM music_credential_reward_logs WHERE credential_id=? AND day_key=?",["credential-a",today]),null);
  assert.deepEqual(await db.queryOne("SELECT * FROM song_download_quota_states WHERE subject_key=?", [userId]),before);
  const backfillNow = now + DAY_MS;
  const historical = await runRewardBatch(db,{mode:"history"},false,backfillNow);
  assert.equal(historical.totalAmount,3);
  await assert.rejects(runRewardBatch(db,{mode:"history",token:"stale"},true,backfillNow),/重新预览/);
  assert.deepEqual(await db.queryOne("SELECT * FROM song_download_quota_states WHERE subject_key=?", [userId]),before);
  const actual = await runRewardBatch(db,{mode:"history",token:historical.token},true,backfillNow);
  assert.equal(actual.totalAmount,3);
  await assert.rejects(runRewardBatch(db,{mode:"history",token:historical.token},true,backfillNow),/重新预览/);
  const history = await readUserRewardHistory(db,userId,0,20);
  assert.equal(history.total,2);
  assert.equal(Number(history.list[0].amount),3);
  assert.equal((await readUserRewardHistory(db,"different-user",0,20)).total,0);
  assert.equal(Number((await db.queryOne<{total:number}>("SELECT COUNT(*) total FROM song_download_extra_logs WHERE subject_key=? AND source_type='credential_contribution'",[userId]))?.total),2);
  const previousKey = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  try {
    const input = {source:"kg" as const,name:"admin",cookie:"userid=12; token=test",accountFingerprint:"credential-b",rejectDuplicate:true,enabled:false};
    const adminId = await store.create(input);
    await assert.rejects(store.create(input),/LOGIN_DUPLICATE/);
    assert.equal(await store.deleteAccount(adminId),true);
    const row: SubmissionRow = {id:"new-submission",user_id:userId,credential_id:"new-credential",source:"kg",idempotency_key:"new-key",
      fingerprint:"credential-b",base_revision:null,decision:"approved",reason:null,candidate_encrypted:null,created_at:now,updated_at:now};
    assert.equal(await db.transaction(tx=>activateContribution(tx,row,{cookie:input.cookie,fingerprint:row.fingerprint,name:"contributor",mode:"auto",
      check:"passed",validUntil,nextCheckAt:validUntil,now},row.credential_id!)),true);
    assert.equal((await resolveContributionTarget(db,"kg",["credential-b"]))[0]?.id,"new-credential");
    await assert.rejects(store.create(input),/LOGIN_DUPLICATE/);
  } finally {
    if (previousKey === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previousKey;
  }
});
