import assert from "node:assert/strict";
import test from "node:test";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {initializeDatabase} from "../../db/appDb";
import {claimGrantBatch,readBatch,releaseGrantBatch} from "../../db/userBenefitGrantStore";
import {listGrantRecords} from "../../db/userBenefitGrantQueryStore";
import {processGrantUser} from "./worker";
import {previewGrant,submitGrant,retryGrant,getGrantSummary,getGrantBatches} from "./service";
import {adminExtraLedger,adminExtraLedgerReconcile} from "../extraQuotaLedgerService";
import {normalizeGrant} from "./validation";
test("权益发放：预览、组合原子事务、幂等、租约恢复、失败重试、流水",async()=>{
 const folder=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-benefits-"));
 process.env.DB_TYPE="SQLITE";process.env.PISA_APP_DB_PATH=path.join(folder,"fixture.db");
 const db=await initializeDatabase();
 const add=async(id:string)=>db.execute("INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",[id,id+"@example.invalid",id,"hash","","default",1,1]);
 try{
 await add("u1");await add("u2");
 const raw={userIds:["u2","u1","u1","u3"],benefits:[{type:"vip",vipLevel:1,mode:"duration_days",durationDays:7},{type:"extra_downloads",amount:100}],remark:"组合测试"};
 const p=await previewGrant(raw,"admin");assert.equal(p.eligibleCount,2);assert.equal(p.missingCount,1);assert.equal(p.summary.extraDownloadTotal,200);
 await assert.rejects(submitGrant({...raw,remark:"other",requestId:p.requestId,previewToken:p.previewToken},"admin"),/预览/);
 await assert.rejects(submitGrant({...raw,requestId:p.requestId,previewToken:p.previewToken},"other-admin"),/预览/);
 await assert.rejects(submitGrant({...raw,requestId:"different-id",previewToken:p.previewToken},"admin"),/预览/);
 const req={...raw,requestId:p.requestId,previewToken:p.previewToken};
 const created=await submitGrant(req,"admin");assert.equal(created.totalCount,3);
 assert.equal((await submitGrant(req,"admin")).id,created.id);
 await assert.rejects(submitGrant({...req,remark:"different"},"admin"),/提交 ID/);
 const first=await claimGrantBatch(db,"worker-one");assert.ok(first);
 assert.equal(await claimGrantBatch(db,"worker-two"),null);
 assert.equal(await processGrantUser(db,first),true);
 const vipBefore=await db.queryOne<{vip_expires_at:number}>("SELECT vip_expires_at FROM users WHERE id='u1'");
 await db.execute("UPDATE user_benefit_grant_batches SET lease_until=0 WHERE id=?",[created.id]);
 const second=await claimGrantBatch(db,"worker-two");assert.ok(second);
 assert.equal(await processGrantUser(db,first),false);
 // 注入永久次数写入失败，验证同一用户 VIP 已更新但事务完整回滚。
 await db.execute("CREATE TRIGGER fail_benefit_quota BEFORE INSERT ON song_download_extra_logs WHEN NEW.subject_key='u2' AND NEW.source_type='benefit_grant' BEGIN SELECT RAISE(ABORT,'injected'); END");
 while(await processGrantUser(db,second)){}
 const ended=await readBatch(db,created.id);assert.equal(ended?.status,"partial_failed");assert.equal(ended?.success_count,1);assert.equal(ended?.failed_count,2);
 assert.equal((await db.queryOne<{vip_enabled:number}>("SELECT vip_enabled FROM users WHERE id='u2'"))?.vip_enabled,0);
 assert.equal((await adminExtraLedger({subjectKey:"u2"})).total,0);
 assert.equal((await listGrantRecords(db,{status:"failed"},created.id)).total,2);
 await db.execute("DROP TRIGGER fail_benefit_quota");await add("u3");
 await retryGrant(created.id,"admin");
 const third=await claimGrantBatch(db,"worker-three");assert.ok(third);
 while(await processGrantUser(db,third)){}
 await releaseGrantBatch(db,third);
 const final=await readBatch(db,created.id);assert.equal(final?.status,"succeeded");assert.equal(final?.success_count,3);assert.equal(final?.failed_count,0);
 assert.deepEqual(await db.queryOne("SELECT vip_expires_at FROM users WHERE id='u1'"),vipBefore);
 const rows=await adminExtraLedger({sourceType:"benefit_grant"});assert.equal(rows.total,3);assert.equal(rows.list.every(r=>r.delta===100&&r.batchId===created.id&&r.actor==="admin"),true);
 assert.equal((await adminExtraLedgerReconcile({})).total,0);
 const detail=await listGrantRecords(db,{},created.id);assert.equal(detail.list.filter(r=>r.attemptCount===2).length,2);
 assert.ok(detail.list.every(r=>r.result.extra_downloads.ledgerId));
 assert.equal((await getGrantBatches({userId:"u2",type:"extra_downloads",limit:1})).total,1);
 assert.deepEqual(await getGrantSummary({}),{batchCount:1,successCount:3,failedCount:0,extraDownloadTotal:300});
 await assert.rejects(retryGrant(created.id,"admin"),/失败批次/);
 assert.throws(()=>normalizeGrant({...raw,userIds:Array.from({length:501},(_,i)=>"u"+i)}));
 assert.throws(()=>normalizeGrant({...raw,benefits:[{type:"notification"}]}));
 assert.throws(()=>normalizeGrant({...raw,benefits:[{type:"extra_downloads",amount:-1}]}));
 assert.throws(()=>normalizeGrant({...raw,remark:" "}));
 }finally{await db.close();fs.rmSync(folder,{recursive:true,force:true});}
});
