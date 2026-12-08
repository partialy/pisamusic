import assert from "node:assert/strict";
import test from "node:test";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { initializeDatabase, CREATE_SQL } from "./appDb";
import { acquireDownloadQuotaInTx, acquireDownloadQuotaTx, adjustExtraQuotaInTx, deleteSubjectQuotaState, type SongDownloadAcquireInput } from "./songDownloadStore";
import { batchUpsertQuotaStateOverride } from "./songDownloadAdminStore";
import { adminExtraLedger, adminExtraLedgerSummary, adminExtraLedgerDetail, adminExtraLedgerExport, adminExtraLedgerReconcile, userExtraLedger } from "../services/extraQuotaLedgerService";
import { insertMusicDownloadPlan, issueMusicDownloadTask, readMusicDownloadPlan } from "./musicDownloadPlanStore";
import { extraQuotaLedgerMetaTable } from "./schema/extraQuotaLedgerSchema";
import { MYSQL_TABLES_V34 } from "./schema/mysql/tables";
import { validateRecoveryTable, SCHEMA_VERSION } from "./schema/runner";
import type { DbClient } from "./core/types";

test("v35 永久次数账本：旧流水保留，增减/批次/幂等/回滚/注销/查询", async () => {
  const folder=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-extra-ledger-"));
  const filename=path.join(folder,"fixture.db");
  process.env.DB_TYPE="SQLITE"; process.env.PISA_APP_DB_PATH=filename;
  const raw=new DatabaseSync(filename);
  raw.exec(CREATE_SQL);
  raw.exec("DROP TABLE song_download_extra_log_meta");
  raw.exec("INSERT INTO song_download_extra_logs VALUES ('legacy','user','u1',10,10,'register_gift','u1','',1)");
  raw.exec("INSERT INTO song_download_quota_states (subject_type,subject_key,override_enabled,extra_balance,day_key,day_used,week_key,week_used,month_key,month_used,total_used,updated_at) VALUES ('user','u1',0,10,'',0,'',0,'',0,0,1)");
  raw.close();
  const db=await initializeDatabase();
  try {
    assert.equal(SCHEMA_VERSION,35);
    assert.equal((await adminExtraLedger({subjectKey:"u1"})).list[0].legacy,true);
    await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",["u1","u1@example.invalid","user-one","hash","","default",1,1]);
    await db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",["u2","u2@example.invalid","user-two","hash","","default",1,1]);
    const grant={subjectType:"user" as const,subjectKey:"u1",delta:100,sourceType:"credential_contribution" as const,refId:"reward1",nowMs:1000};
    await db.transaction(tx=>adjustExtraQuotaInTx(tx,grant));
    await db.transaction(tx=>adjustExtraQuotaInTx(tx,grant));
    await assert.rejects(db.transaction(async tx=>{await adjustExtraQuotaInTx(tx,{...grant,refId:"rollback"});throw Error("rollback");}),/rollback/);
    const patch={overrideEnabled:true,dailyLimit:0,weeklyLimit:0,monthlyLimit:0,totalLimit:0,actor:"admin",operationId:"batch-123",extraDelta:5};
    await batchUpsertQuotaStateOverride([{subjectType:"user",subjectKey:"u1"},{subjectType:"user",subjectKey:"u2"}],patch);
    await batchUpsertQuotaStateOverride([{subjectType:"user",subjectKey:"u1"},{subjectType:"user",subjectKey:"u2"}],patch);
    const req:SongDownloadAcquireInput={subjectType:"user",subjectKey:"u1",userId:"u1",deviceId:"dev",deviceKind:"android",platform:"android",clientIp:"",clientBatchId:"batch-charge",items:[{source:"kg",songId:"s1",name:"歌曲",singer:"",album:"",cover:"",durationMs:null,qualityKey:"kg:128"},{source:"kg",songId:"s2",name:"歌曲2",singer:"",album:"",cover:"",durationMs:null,qualityKey:"kg:128"}]};
    const charged=await acquireDownloadQuotaTx(req);
    assert.equal(charged.extraChargedCount,2);
    assert.equal((await acquireDownloadQuotaTx(req)).deduplicated,true);
    await insertMusicDownloadPlan("test-plan","{}");
    await assert.rejects(db.transaction(async tx=>{
      await acquireDownloadQuotaInTx(tx,{...req,clientBatchId:"rollback-download"});
      await issueMusicDownloadTask(tx,"test-plan",{task:"kg:128"});
      throw Error("rollback-download");
    }),/rollback-download/);
    assert.equal((await readMusicDownloadPlan("test-plan"))?.issued_json,"{}");
    const rows=await adminExtraLedger({subjectType:"user",subjectKey:"u1"});
    assert.equal(rows.total,4);
    assert.deepEqual(rows.list.map(r=>r.sequence),[3,2,1,null]);
    assert.deepEqual(rows.list.map(r=>r.delta),[-2,5,100,10]);
    assert.equal(rows.list[1].actor,"admin");assert.equal(rows.list[1].batchId,"batch-123");
    const detail=await adminExtraLedgerDetail(rows.list[0].id);
    assert.equal(Number(detail?.download?.extra_charged_count),2);
    assert.equal((await adminExtraLedgerSummary({subjectKey:"u1"})).currentBalance,113);
    assert.equal((await userExtraLedger("u1",{subjectKey:"u2",subjectType:"device"})).total,4);
    assert.equal("actor" in (await userExtraLedger("u1",{})).list[0],false);
    assert.equal((await adminExtraLedgerReconcile({})).total,0);
    const csv=await adminExtraLedgerExport({subjectKey:"u1"});
    assert.equal(csv.total,4);assert.match(csv.csv,/credential_contribution/);
    await db.transaction(tx=>deleteSubjectQuotaState(tx,"user","u1","admin"));
    const closed=(await adminExtraLedger({subjectType:"user",subjectKey:"u1"})).list[0];
    assert.equal(closed.sourceType,"subject_closed");assert.equal(closed.delta,-113);assert.equal(closed.balanceAfter,0);
    assert.equal((await adminExtraLedgerReconcile({})).total,0);
    await db.execute("DELETE FROM users WHERE id='u1'");
    await assert.rejects(db.transaction(tx=>adjustExtraQuotaInTx(tx,{...grant,refId:"after-close"})),/已注销/);
    await assert.rejects(acquireDownloadQuotaTx({...req,clientBatchId:"after-close"}),/已注销/);
    await db.execute("UPDATE song_download_quota_states SET extra_balance=9 WHERE subject_key='u2'");
    assert.equal((await adminExtraLedgerReconcile({})).list[0].difference,4);
  } finally { await db.close();fs.rmSync(folder,{recursive:true,force:true}); }
});

test("MySQL 5.7 新增表 DDL 可被结构校验器识别且保留 v34 描述符",async()=>{
  assert.equal(MYSQL_TABLES_V34.some(t=>t.name===extraQuotaLedgerMetaTable.name),false);
  const fake={
    query:async(sql:string)=>sql.includes("INFORMATION_SCHEMA.COLUMNS")?extraQuotaLedgerMetaTable.columns.map(c=>({name:c.name,type:c.type.toLowerCase(),nullable:"NO",extra:""})):[
      {name:"PRIMARY",column:"log_id",position:1,nonUnique:0,prefix:null},
      ...["subject_type","subject_key","sequence_no"].map((column,i)=>({name:"uq_extra_log_seq",column,position:i+1,nonUnique:0,prefix:null})),
      {name:"uq_extra_log_op",column:"operation_key",position:1,nonUnique:0,prefix:null},
    ],
    queryOne:async()=>({engine:"InnoDB"})
  } as unknown as DbClient;
  await validateRecoveryTable(fake,extraQuotaLedgerMetaTable.name,extraQuotaLedgerMetaTable.createSql);
});
