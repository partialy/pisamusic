import {randomUUID} from "node:crypto";
import type {DbClient,DbTransaction} from "./core/types";
import {BenefitError,type BatchRow,type RecordRow,type GrantInput,type UserSnapshot} from "../services/benefitGrants/types";
export const lock=(tx:DbTransaction)=>tx.dialect==="mysql"?" FOR UPDATE":"";
export const readBatch=(db:DbTransaction,id:string,locked=false)=>db.queryOne<BatchRow>("SELECT * FROM user_benefit_grant_batches WHERE id=?"+(locked?lock(db):""),[id]);
export const readRequest=(db:DbTransaction,id:string)=>db.queryOne<BatchRow>("SELECT * FROM user_benefit_grant_batches WHERE request_id=?",[id]);
export async function createGrantBatch(db:DbClient,requestId:string,hash:string,input:GrantInput,operator:string,now=Date.now()){
 const verify=(row:BatchRow)=>{if(row.request_hash!==hash||row.operator!==operator)throw new BenefitError("提交 ID 已被其他请求使用",409,"REQUEST_CONFLICT");return row;};
 const existing=await readRequest(db,requestId);if(existing)return verify(existing);
 const id=randomUUID();
 try{return await db.transaction(async tx=>{
  await tx.execute("INSERT INTO user_benefit_grant_batches(id,request_id,request_hash,benefits_json,remark,operator,status,total_count,success_count,failed_count,retry_count,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,'pending',?,0,0,0,0,?,?)",[id,requestId,hash,JSON.stringify(input.benefits),input.remark,operator,input.userIds.length,now,now]);
  for(const userId of input.userIds){
   const user=await tx.queryOne<UserSnapshot>("SELECT id,username,display_name FROM users WHERE id=?",[userId]);
   await tx.execute("INSERT INTO user_benefit_grant_records(id,batch_id,user_id,username_snapshot,nickname_snapshot,status,attempt_count,attempt_history_json,created_at,updated_at) VALUES(?,?,?,?,?,'pending',0,'[]',?,?)",[randomUUID(),id,userId,user?.username??"",user?.display_name??user?.username??"",now,now]);
  }
  return (await readBatch(tx,id))!;
 });}catch(e){const row=await readRequest(db,requestId);if(row)return verify(row);throw e;}
}
export async function claimGrantBatch(db:DbClient,owner:string,now=Date.now()){
 return db.transaction(async tx=>{
  const row=await tx.queryOne<BatchRow>("SELECT * FROM user_benefit_grant_batches WHERE status='pending' OR (status='running' AND lease_until<=?) ORDER BY created_at,id LIMIT 1"+lock(tx),[now]);
  if(!row)return null;
  const result=await tx.execute("UPDATE user_benefit_grant_batches SET status='running',lease_owner=?,lease_until=?,revision=revision+1,started_at=COALESCE(started_at,?),updated_at=? WHERE id=? AND revision=?",[owner,now+30000,now,now,row.id,Number(row.revision)]);
  if(!result.affectedRows)return null;return readBatch(tx,row.id);
 });
}
export async function ownedBatch(tx:DbTransaction,claim:BatchRow,now=Date.now()){
 const row=await readBatch(tx,claim.id,true);
 return row&&row.status==="running"&&row.lease_owner===claim.lease_owner&&Number(row.revision)===Number(claim.revision)&&Number(row.lease_until)>now?row:null;
}
export async function renewGrantBatch(db:DbClient,claim:BatchRow,now=Date.now()){
 return (await db.execute("UPDATE user_benefit_grant_batches SET lease_until=?,updated_at=? WHERE id=? AND status='running' AND lease_owner=? AND revision=? AND lease_until>?",[now+30000,now,claim.id,claim.lease_owner,Number(claim.revision),now])).affectedRows>0;
}
export async function releaseGrantBatch(db:DbClient,claim:BatchRow){
 await db.execute("UPDATE user_benefit_grant_batches SET status='pending',lease_owner=NULL,lease_until=NULL,revision=revision+1,updated_at=? WHERE id=? AND status='running' AND lease_owner=? AND revision=?",[Date.now(),claim.id,claim.lease_owner,Number(claim.revision)]);
}
export const nextRecord=(tx:DbTransaction,id:string)=>tx.queryOne<RecordRow>("SELECT * FROM user_benefit_grant_records WHERE batch_id=? AND status='pending' ORDER BY user_id,id LIMIT 1"+lock(tx),[id]);
export async function updateProgress(tx:DbTransaction,id:string,now=Date.now()){
 const counts=await tx.queryOne<{n:number;s:number;f:number}>("SELECT COUNT(*) n, SUM(CASE WHEN status='succeeded' THEN 1 ELSE 0 END) s, SUM(CASE WHEN status='failed' THEN 1 ELSE 0 END) f FROM user_benefit_grant_records WHERE batch_id=?",[id]);
 const n=Number(counts?.n??0),s=Number(counts?.s??0),f=Number(counts?.f??0),done=s+f===n;
 const status=done?(f===0?"succeeded":s===0?"failed":"partial_failed"):"running";
 await tx.execute("UPDATE user_benefit_grant_batches SET success_count=?,failed_count=?,status=?,completed_at=?,updated_at=?"+(done?",lease_owner=NULL,lease_until=NULL":"")+" WHERE id=?",[s,f,status,done?now:null,now,id]);return done;
}
export async function retryGrantBatch(db:DbClient,id:string,operator:string){
 return db.transaction(async tx=>{
 const row=await readBatch(tx,id,true);if(!row)throw new BenefitError("批次不存在",404);
 if(row.status!=="partial_failed"&&row.status!=="failed")throw new BenefitError("仅失败批次可以重试",409);
 const now=Date.now();
 const failed=await tx.query<RecordRow>("SELECT * FROM user_benefit_grant_records WHERE batch_id=? AND status='failed'"+lock(tx),[id]);
 for(const r of failed){
 const h=JSON.parse(r.attempt_history_json) as unknown[];h.push({action:"retry",operator,at:now});
 await tx.execute("UPDATE user_benefit_grant_records SET status='pending',error_code=NULL,error_message=NULL,completed_at=NULL,attempt_history_json=?,updated_at=? WHERE id=?",[JSON.stringify(h.slice(-20)),now,r.id]);}
 await tx.execute("UPDATE user_benefit_grant_batches SET status='pending',failed_count=0,retry_count=retry_count+1,lease_owner=NULL,lease_until=NULL,revision=revision+1,completed_at=NULL,updated_at=? WHERE id=?",[now,id]);
 return (await readBatch(tx,id))!;
 });
}
