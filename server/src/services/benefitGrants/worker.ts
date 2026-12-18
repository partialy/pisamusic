import {randomUUID} from "node:crypto";
import type {DbClient,DbTransaction} from "../../db/core/types";
import {claimGrantBatch,ownedBatch,nextRecord,updateProgress,renewGrantBatch,releaseGrantBatch,lock} from "../../db/userBenefitGrantStore";
import {BenefitError,type BatchRow,type RecordRow,type Benefit,type UserSnapshot} from "./types";
import {validateTiers} from "./validation";
import {executeBenefit} from "./registry";
import {sendTemplatedNotification} from "../notificationService";

function formatBenefitSummary(benefits: Benefit[]): string {
 const parts: string[] = [];
 for (const b of benefits) {
  if (b.type === "vip") {
   parts.push(b.mode === "duration_days" ? `VIP ${b.durationDays} 天` : "VIP 权益");
  } else if (b.type === "extra_downloads") {
   parts.push(`${b.amount} 次永久下载`);
  }
 }
 return parts.join(" + ") || "账号权益";
}
const transient=(e:unknown)=>["ER_LOCK_DEADLOCK","ER_LOCK_WAIT_TIMEOUT","SQLITE_BUSY","SQLITE_LOCKED"].includes(String((e as {code?:string})?.code));
async function snapshot(tx:DbTransaction,userId:string){
 const user=await tx.queryOne<UserSnapshot>("SELECT id,username,display_name,vip_enabled,vip_level,vip_expires_at FROM users WHERE id=?"+lock(tx),[userId]);
 if(!user)throw new BenefitError("用户已注销或不存在",400,"USER_NOT_FOUND");
 const quota=await tx.queryOne<{extra_balance:number}>("SELECT extra_balance FROM song_download_quota_states WHERE subject_type='user' AND subject_key=?"+lock(tx),[userId]);
 return {vipEnabled:!!Number(user.vip_enabled),vipLevel:Number(user.vip_level),vipExpiresAt:user.vip_expires_at===null?null:Number(user.vip_expires_at),extraBalance:Number(quota?.extra_balance??0)};
}
function history(record:RecordRow,result:unknown){return JSON.stringify([...(JSON.parse(record.attempt_history_json) as unknown[]),result].slice(-20));}
export async function processGrantUser(db:DbClient,claim:BatchRow):Promise<boolean>{
 let record:RecordRow|null=null;
 for(let attempt=0;attempt<3;attempt++){
 try{return await db.transaction(async tx=>{
  const batch=await ownedBatch(tx,claim);if(!batch)return false;
  const current=await nextRecord(tx,batch.id);record=current;if(!current){await updateProgress(tx,batch.id);return false;}
  const now=Date.now(),benefits=JSON.parse(batch.benefits_json) as Benefit[];
  const before=await snapshot(tx,current.user_id);
  await validateTiers(tx,benefits);
  const result:Record<string,unknown>={};
  for(const benefit of benefits)result[benefit.type]=await executeBenefit({tx,batch,record:current,now},benefit);
  const after=await snapshot(tx,current.user_id);
  if(Number(batch.lease_until)<=Date.now())throw new BenefitError("任务租约已失效",409,"LEASE_LOST");
  await tx.execute("UPDATE user_benefit_grant_records SET status='succeeded',before_json=?,after_json=?,result_json=?,attempt_count=attempt_count+?,attempt_history_json=?,completed_at=?,updated_at=? WHERE id=? AND status='pending'",[JSON.stringify(before),JSON.stringify(after),JSON.stringify(result),attempt+1,history(current,{at:now,status:"succeeded",attempts:attempt+1}),now,now,current.id]);
  const hasMore = !await updateProgress(tx,batch.id,now);
  await sendTemplatedNotification({
   userId: current.user_id,
   templateCode: "benefit_granted",
   dedupeKey: `benefit:${current.id}`,
   variables: {
    benefitSummary: formatBenefitSummary(benefits),
    remark: batch.remark || "管理员发放",
    grantedAt: new Date(now + 8 * 3600_000).toISOString().slice(0, 16).replace("T", " "),
   },
   db: tx,
  }).catch(() => undefined);
  return hasMore;
 });}catch(e){
  if(e instanceof BenefitError&&e.code==="LEASE_LOST")return false;
  if(transient(e)&&attempt<2){await new Promise(r=>setTimeout(r,50*(attempt+1)));continue;}
  const failed=record as RecordRow|null;
  if(!failed)throw e;
  const code=e instanceof BenefitError?e.code:transient(e)?"DB_BUSY":"GRANT_FAILED";
  const message=e instanceof BenefitError?e.message:transient(e)?"数据库繁忙，请重试":"权益发放失败，请检查后重试";
  return db.transaction(async tx=>{
   const batch=await ownedBatch(tx,claim);if(!batch)return false;
   const current=await tx.queryOne<RecordRow>("SELECT * FROM user_benefit_grant_records WHERE id=? AND status='pending'"+lock(tx),[failed.id]);if(!current)return true;
   const now=Date.now();
   await tx.execute("UPDATE user_benefit_grant_records SET status='failed',error_code=?,error_message=?,attempt_count=attempt_count+?,attempt_history_json=?,completed_at=?,updated_at=? WHERE id=?",[code,message,attempt+1,history(current,{at:now,status:"failed",code,attempts:attempt+1}),now,now,current.id]);
   return !await updateProgress(tx,batch.id,now);
  });
 }}
 return false;
}
export class BenefitGrantWorker {
 private timer?:ReturnType<typeof setInterval>;private running?:Promise<void>;private active=false;private owner=randomUUID();
 constructor(private db:DbClient){}
 start(){if(this.active)return;this.active=true;this.timer=setInterval(()=>this.tick(),1000);this.timer.unref();this.tick();}
 async stop(){this.active=false;if(this.timer)clearInterval(this.timer);this.timer=undefined;await this.running;}
 private tick(){if(!this.active||this.running)return;this.running=this.run().catch(()=>console.warn("[benefit-grant] 执行扫描失败")).finally(()=>{this.running=undefined;});}
 private async run(){
 const claim=await claimGrantBatch(this.db,this.owner);if(!claim)return;
 try{while(this.active){if(!await renewGrantBatch(this.db,claim))break;if(!await processGrantUser(this.db,claim))break;}}
 finally{await releaseGrantBatch(this.db,claim);}
 }
}
